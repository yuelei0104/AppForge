package com.yuelei.appforge.workspace.vue;

import cn.hutool.json.JSONUtil;
import com.yuelei.appforge.workspace.AppGenerationService;
import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.yuelei.appforge.workspace.error.GenerationFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** A browser process tree inside an OS resource boundary. Never falls back to host Chrome. */
@Component
public class DockerPageCheck {
    private static final long MAX_INPUT_BYTES = 16L * 1024 * 1024;
    private static final long MAX_OUTPUT_BYTES = 2L * 1024 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Value("${appforge.page-check.image:appforge-page-check:1}")
    private String image = "appforge-page-check:1";

    public String render(ProjectTask task, Map<String, String> runtime, String route, String csp) {
        task.check();
        Path input = null;
        Path output = null;
        Process process = null;
        String name = "appforge-page-check-" + UUID.randomUUID();
        AtomicBoolean active = new AtomicBoolean(true);
        try {
            input = Files.createTempFile("appforge-page-input-", ".json");
            output = Files.createTempFile("appforge-page-output-", ".html");
            String request = JSONUtil.toJsonStr(Map.of("runtime", runtime, "route", route, "csp", csp));
            if (request.getBytes(StandardCharsets.UTF_8).length > MAX_INPUT_BYTES)
                throw failure("ENV_PAGE_CHECK_INPUT_LIMIT", "页面检查产物超出大小限制");
            Files.writeString(input, request, StandardCharsets.UTF_8);
            // The container runs as an unprivileged user; only this generated artifact is shared.
            if (Files.getFileStore(input).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(input, Set.of(PosixFilePermission.OWNER_READ,
                        PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ));
            process = new ProcessBuilder(command(input, name))
                    .redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            Process running = process;
            task.onCancel(() -> {
                if (active.get()) {
                    destroy(running);
                    remove(name);
                }
            });
            long deadline = System.nanoTime() + TIMEOUT.toNanos();
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                task.check();
                if (Files.size(output) > MAX_OUTPUT_BYTES)
                    throw failure("ENV_PAGE_CHECK_OUTPUT_LIMIT", "页面检查输出超出大小限制");
                if (System.nanoTime() >= deadline)
                    throw failure("ENV_PAGE_CHECK_TIMEOUT", "隔离页面检查超时，请稍后重试");
            }
            task.check();
            int exit = process.exitValue();
            if (exit == 137 || exit == 23)
                throw failure("ENV_PAGE_CHECK_RESOURCE_LIMIT", "页面检查进程被终止或超出资源限制");
            if (exit == 124)
                throw failure("ENV_PAGE_CHECK_TIMEOUT", "隔离页面检查超时，请稍后重试");
            if (exit == 24)
                throw failure("ENV_PAGE_CHECK_OUTPUT_LIMIT", "页面检查输出超出大小限制");
            if (exit == 22)
                throw failure("ENV_PAGE_CHECK_INPUT_LIMIT", "页面检查输入不符合限制");
            if (exit != 0)
                throw failure("ENV_PAGE_CHECK_UNAVAILABLE",
                        "隔离页面检查不可用，请确认 Docker 和预构建浏览器镜像可用");
            if (Files.size(output) > MAX_OUTPUT_BYTES)
                throw failure("ENV_PAGE_CHECK_OUTPUT_LIMIT", "页面检查输出超出大小限制");
            return Files.readString(output, StandardCharsets.UTF_8);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AppGenerationService.GenerationStoppedException();
        } catch (IOException unavailable) {
            throw failure("ENV_PAGE_CHECK_UNAVAILABLE",
                    "隔离页面检查不可用，请确认 Docker 可用且镜像已预先构建");
        } finally {
            active.set(false);
            destroy(process);
            if (process != null) remove(name);
            delete(input);
            delete(output);
        }
    }

    List<String> command(Path input, String name) {
        if (image == null || !image.matches("[a-zA-Z0-9][a-zA-Z0-9._/:@-]{0,255}"))
            throw failure("ENV_PAGE_CHECK_UNAVAILABLE", "页面检查镜像配置无效");
        String path = input.toAbsolutePath().normalize().toString();
        if (path.contains(",") || path.contains("\n") || path.contains("\r"))
            throw failure("ENV_PAGE_CHECK_UNAVAILABLE", "页面检查临时文件路径不可用");
        return List.of("docker", "run", "--rm", "--init", "--pull=never", "--name", name,
                "--network", "none", "--memory", "512m", "--memory-swap", "512m",
                "--cpus", "1", "--pids-limit", "128", "--read-only", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--user", "10001:10001",
                "--shm-size", "64m", "--tmpfs", "/tmp:rw,nosuid,nodev,noexec,size=192m",
                "--mount", "type=bind,source=" + path + ",target=/input.json,readonly",
                image, "/input.json");
    }

    private static void remove(String name) {
        Process cleanup = null;
        try {
            cleanup = new ProcessBuilder("docker", "rm", "-f", name)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            cleanup.waitFor(3, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
            // --rm and the worker's independent wall-clock deadline also bound orphan lifetime.
        } finally {
            destroy(cleanup);
        }
    }

    private static void destroy(Process process) {
        if (process == null) return;
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        if (process.isAlive()) process.destroyForcibly();
    }

    private static void delete(Path path) {
        if (path == null) return;
        try { Files.deleteIfExists(path); } catch (IOException ignored) { }
    }

    private static BuildFailureException failure(String code, String message) {
        return new BuildFailureException(new GenerationFailure(null, "ENVIRONMENT", code,
                "PAGE_CHECK", message, null, null, null, null, true,
                "请检查隔离浏览器环境后重试；不会自动改用宿主机 Chrome。"), null);
    }
}
