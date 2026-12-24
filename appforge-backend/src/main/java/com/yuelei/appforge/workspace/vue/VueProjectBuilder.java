package com.yuelei.appforge.workspace.vue;

import com.yuelei.appforge.exception.*;
import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.yuelei.appforge.workspace.error.BuildLogParser;
import com.yuelei.appforge.workspace.error.GenerationFailure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** 固定的构建流水线在无网络独立容器中执行，不运行模型提供的宿主机命令。 */
@Component
public class VueProjectBuilder {
    @Value("${appforge.vue-build.image:appforge-vue-builder:20.19.0}")
    private String image;

    protected Process start(List<String> command, Path log) throws IOException {
        return new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
    }

    public Map<String, String> build(ProjectTask task) {
        task.seal();
        phase(task, "build", "构建网站", 180, "none", List.of("npm", "run", "build"));
        return collect(task);
    }

    private void phase(
            ProjectTask task,
            String operation,
            String message,
            int seconds,
            String network,
            List<String> action) {
        task.check();
        String name = "appforge-vue-" + UUID.randomUUID().toString().replace("-", "");
        task.container.set(name);
        task.event(operation, operation, "", "RUNNING", message);
        List<String> command =
                new ArrayList<>(
                        List.of(
                                "docker",
                                "run",
                                "--rm",
                                "--name",
                                name,
                                "--network",
                                network,
                                "--memory",
                                "512m",
                                "--cpus",
                                "1",
                                "--pids-limit",
                                "128",
                                "--cap-drop",
                                "ALL",
                                "--security-opt",
                                "no-new-privileges",
                                "--read-only",
                                "--tmpfs",
                                "/tmp:rw,nosuid,size=128m",
                                "--mount",
                                "type=bind,source=" + task.root + ",target=/project",
                                "--workdir",
                                "/project",
                                "--env",
                                "HOME=/tmp",
                                "--env",
                                "npm_config_cache=/tmp/npm-cache",
                                image));
        String user = "1000:1000";
        try {
            user =
                    Files.getAttribute(task.root, "unix:uid")
                            + ":"
                            + Files.getAttribute(task.root, "unix:gid");
        } catch (Exception unsupported) {
            /* Windows 目录由 Docker Desktop 映射。 */
        }
        command.addAll(command.size() - 1, List.of("--user", user));
        command.addAll(action);
        Path logPath = task.root.resolve(".build-" + operation + ".log");
        try {
            task.check();
            Process process = start(command, logPath);
            task.process.set(process);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                task.check();
                if (System.nanoTime() > deadline) throw timedOut(seconds, logPath);
            }
            task.check();
            if (process.exitValue() != 0) {
                String log = readLog(logPath);
                throw new BuildFailureException(BuildLogParser.parse(log, task, image), log);
            }
            task.event(operation, operation, "", "SUCCEEDED", message + "已完成");
        } catch (IOException e) {
            throw BuildFailureException.environment(
                    "ENV_DOCKER_UNAVAILABLE",
                    "工程构建服务暂不可用",
                    true,
                    "请确认 Docker Desktop 或 Docker Linux 容器引擎已启动，然后重试。");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BuildFailureException.environment(
                    "ENV_BUILD_INTERRUPTED",
                    "工程构建已中断",
                    true,
                    "请稍后重试；如持续中断，请检查后端任务状态。");
        } finally {
            Process p = task.process.getAndSet(null);
            if (p != null && p.isAlive()) p.destroyForcibly();
            removeContainer(task);
        }
    }

    private BuildFailureException timedOut(int seconds, Path logPath) {
        GenerationFailure failure =
                new GenerationFailure(
                        null,
                        "ENVIRONMENT",
                        "ENV_BUILD_TIMEOUT",
                        "BUILD",
                        "工程构建超时（" + seconds + " 秒）",
                        null,
                        null,
                        null,
                        null,
                        true,
                        "可稍后重试；如持续超时，请简化工程规模并检查构建服务资源。");
        return new BuildFailureException(failure, readLog(logPath));
    }

    private String readLog(Path logPath) {
        try {
            return Files.readString(logPath, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "";
        }
    }

    public void removeContainer(ProjectTask task) {
        String name = task.container.getAndSet(null);
        if (name == null) return;
        try {
            Process p =
                    new ProcessBuilder("docker", "rm", "-f", name)
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .start();
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (IOException ignored) {
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    protected Map<String, String> collect(ProjectTask task) {
        task.check();
        Path dist = task.root.resolve("dist");
        Map<String, String> result = new LinkedHashMap<>();
        long size = 0;
        try (var stream = Files.walk(dist)) {
            for (Path path : stream.toList()) {
                task.check();
                ThrowUtils.throwIf(
                        Files.isSymbolicLink(path), ErrorCode.OPERATION_ERROR, "构建产物不能包含符号链接");
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = "dist/" + dist.relativize(path).toString().replace('\\', '/');
                ThrowUtils.throwIf(
                        !VueProjectFiles.runtimePath(name),
                        ErrorCode.OPERATION_ERROR,
                        "构建产物包含不支持的文件");
                size += Files.size(path);
                ThrowUtils.throwIf(
                        size > 3000000 || result.size() >= 50, ErrorCode.OPERATION_ERROR, "构建产物过大");
                result.put(name, Files.readString(path, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "工程未生成有效的构建产物");
        }
        ThrowUtils.throwIf(
                result.getOrDefault("dist/index.html", "").isBlank(),
                ErrorCode.OPERATION_ERROR,
                "工程未生成首页");
        return result;
    }
}
