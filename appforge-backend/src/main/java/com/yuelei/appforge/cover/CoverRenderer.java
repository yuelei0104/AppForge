package com.yuelei.appforge.cover;

import com.yuelei.appforge.workspace.vue.WindowsJob;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

import javax.imageio.*;

/** 封面截图使用系统 Chrome 的 headless CLI，不依赖与 Chrome 版本绑定的 ChromeDriver。 */
@Component
public class CoverRenderer {
    private static final int SCREENSHOT_TIMEOUT_SECONDS = 35;

    /** An attempt owns its browser; cancellation may only stop that browser's process. */
    public static final class Session implements AutoCloseable {
        private Process process;
        private WindowsJob job;
        private Path profile;
        private boolean closed;

        synchronized void attach(Process value, WindowsJob resourceJob, Path profileDir) {
            if (closed) {
                stop(value, resourceJob);
                if (profileDir != null) AppCoverWorker.removeDirectory(profileDir);
                throw new IllegalStateException("截图已取消");
            }
            process = value;
            job = resourceJob;
            profile = profileDir;
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            stop(process, job);
            if (profile != null) AppCoverWorker.removeDirectory(profile);
        }

        private static void stop(Process value, WindowsJob resourceJob) {
            if (value != null) {
                value.descendants().forEach(ProcessHandle::destroyForcibly);
                value.destroyForcibly();
            }
            if (resourceJob != null) resourceJob.close();
        }
    }

    public Path render(
            URI uri, String marker, Path directory, CoverProperties config, Session session)
            throws Exception {
        var client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        var response =
                client.send(
                        HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                        HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() != 200
                || !marker.equals(response.headers().firstValue("X-AppForge-Cover").orElse("")))
            throw new IllegalStateException("截图页面授权或版本校验失败");

        String chrome = chromeBinary(config);
        Path profile = Files.createTempDirectory("appforge-cover-chrome-");
        Path screenshot = profile.resolve("screenshot.png");
        Process process = null;
        try {
            List<String> command =
                    new ArrayList<>(
                            List.of(
                                    chrome,
                                    "--headless=new",
                                    "--disable-gpu",
                                    "--no-sandbox",
                                    "--disable-dev-shm-usage",
                                    "--disable-extensions",
                                    "--no-first-run",
                                    "--no-default-browser-check",
                                    "--disable-background-networking",
                                    "--hide-scrollbars",
                                    "--force-device-scale-factor=1",
                                    "--window-size=1600,900",
                                    "--user-data-dir=" + profile,
                                    "--virtual-time-budget=5000",
                                    "--screenshot=" + screenshot,
                                    uri.toString()));
            if (config.getChromeArguments() != null) command.addAll(1, config.getChromeArguments());
            process =
                    new ProcessBuilder(command)
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .start();
            WindowsJob job = null;
            try {
                job = WindowsJob.limit(process, 768L * 1024 * 1024, 50, 16);
                session.attach(process, job, profile);
            } catch (RuntimeException error) {
                if (process != null) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
                if (job != null) job.close();
                AppCoverWorker.removeDirectory(profile);
                throw error;
            }
            boolean exited = process.waitFor(SCREENSHOT_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            if (!exited) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new IllegalStateException("截图页面加载超时");
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(screenshot))
                throw new IllegalStateException("截图页面加载失败");
            var image = ImageIO.read(screenshot.toFile());
            if (image == null) throw new IllegalStateException("截图尺寸或格式无效");
            Path output = directory.resolve("cover.jpg");
            var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            try (var stream = ImageIO.createImageOutputStream(output.toFile())) {
                writer.setOutput(stream);
                var parameters = writer.getDefaultWriteParam();
                parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                parameters.setCompressionQuality(.75f);
                var rgb =
                        new java.awt.image.BufferedImage(
                                1600, 900, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var g = rgb.createGraphics();
                g.drawImage(image, 0, 0, 1600, 900, null);
                g.dispose();
                writer.write(null, new IIOImage(rgb, null, null), parameters);
            } finally {
                writer.dispose();
            }
            if (Files.size(output) == 0 || Files.size(output) > 1_048_576)
                throw new IllegalStateException("封面大小无效");
            return output;
        } finally {
            session.close();
        }
    }

    private static String chromeBinary(CoverProperties config) {
        if (config.getChromeBinary() != null && !config.getChromeBinary().isBlank())
            return config.getChromeBinary();
        for (String name :
                List.of(
                        "APPFORGE_COVER_CHROME_BINARY",
                        "APPFORGE_PAGE_CHECK_CHROME_BINARY",
                        "APPFORGE_CHROME_BINARY",
                        "CHROME_PATH")) {
            String value = System.getenv(name);
            if (value != null && !value.isBlank() && Files.isRegularFile(Path.of(value)))
                return value;
        }
        for (String path :
                List.of(
                        "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                        "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
                        "/usr/bin/google-chrome",
                        "/usr/bin/chromium")) {
            if (Files.isRegularFile(Path.of(path))) return path;
        }
        throw new IllegalStateException("未找到可用的 Chrome");
    }
}
