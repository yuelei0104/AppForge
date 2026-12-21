package com.yuelei.appforge.workspace.vue;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import com.yuelei.appforge.cover.CoverProperties;
import com.yuelei.appforge.workspace.AppGenerationService;
import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.yuelei.appforge.workspace.error.GenerationFailure;

import jakarta.annotation.Resource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 构建后的基础页面检查。用临时 HTTP 服务加载 dist，再用系统 Chrome 的
 * headless dump-dom 执行页面脚本，检查入口、静态路由、入口资源引用和未捕获异常。
 *
 * <p>不依赖与浏览器版本绑定的 ChromeDriver；页面检查只是基础验证，不替代业务测试。
 */
@Component
public class VuePageChecker {
    private static final String PAGE_CSP =
            "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline';"
                    + " style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:;"
                    + " font-src 'self' data:; connect-src 'self'; media-src 'self' data: blob:;"
                    + " frame-src 'self'; worker-src 'self'; object-src 'none';"
                    + " base-uri 'none'; form-action 'none';";
    private static final Pattern ROUTE = Pattern.compile("path\\s*:\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern ASSET =
            Pattern.compile("(?:src|href)\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEAD_OPEN =
            Pattern.compile("(?i)<head(?:\\s[^>]*)?>");
    private static final Pattern PAGE_STATE =
            Pattern.compile("data-appforge-state=\"([^\"]+)\"");
    private static final int VIRTUAL_TIME_MS = 4000;

    private static final String PROBE_SCRIPT =
            "(function(){"
                    + "var errs=[];"
                    + "function state(){try{"
                    + "var app=document.getElementById('app');"
                    + "document.documentElement.setAttribute('data-appforge-state',"
                    + "encodeURIComponent(JSON.stringify({"
                    + "errors:errs,ready:document.readyState,"
                    + "text:(document.body?document.body.innerText:'').trim().slice(0,1200),"
                    + "appChildren:app?app.querySelectorAll('*').length:0"
                    + "})));}catch(e){}}"
                    + "function add(v){errs.push(String(v||'script error').slice(0,600));state();}"
                    + "window.addEventListener('error',function(e){"
                    + "add((e.error&&e.error.stack)||e.message||'script error');});"
                    + "window.addEventListener('unhandledrejection',function(e){"
                    + "var r=e.reason;add((r&&r.stack)||String(r||'unhandled rejection'));});"
                    + "setInterval(state,150);"
                    + "window.addEventListener('load',state);"
                    + "state();"
                    + "})();";

    @Resource private CoverProperties coverProperties;

    @Resource private DockerPageCheck isolatedBrowser;

    /** Host mode is an explicit development-only escape hatch, never a sandbox fallback. */
    @Value("${appforge.page-check.mode:docker}")
    private String browserMode = "docker";

    @Value("${appforge.page-check.chrome-binary:}")
    private String configuredChromeBinary = "";

    public void check(
            ProjectTask parent,
            Map<String, String> sources,
            Map<String, String> runtime) {
        parent.check();
        String index = runtime.getOrDefault("dist/index.html", "");
        if (index.isBlank()) {
            throw sourceFailure("SOURCE_PAGE_RESOURCE_MISSING", "页面检查缺少入口文件 index.html");
        }
        List<String> missing = missingAssets(index, runtime);
        if (!missing.isEmpty()) {
            throw sourceFailure(
                    "SOURCE_PAGE_RESOURCE_MISSING",
                    "页面检查发现缺少必要资源：" + String.join("、", missing));
        }
        Map<String, String> served = new HashMap<>(runtime);
        served.put("dist/index.html", injectProbe(index));
        if ("docker".equals(browserMode)) {
            DockerPageCheck browser = isolatedBrowser == null ? new DockerPageCheck() : isolatedBrowser;
            for (String candidate : routes(sources)) {
                parent.check();
                checkState(browser.render(parent, served, candidate, PAGE_CSP), candidate);
            }
            return;
        }
        if (!"host".equals(browserMode))
            throw environmentFailure("ENV_PAGE_CHECK_UNAVAILABLE", "页面检查模式配置无效");
        String chrome = chromeBinary();
        if (chrome == null) {
            throw environmentFailure(
                    "ENV_PAGE_CHECK_UNAVAILABLE", "页面加载检查服务暂不可用：未找到可用的 Chrome");
        }
        String route = "/";
        RuntimeServer server = null;
        NetworkGuard guard = null;
        try {
            server = new RuntimeServer(served);
            guard = new NetworkGuard(server.port);
            for (String candidate : routes(sources)) {
                parent.check();
                route = candidate;
                String url = server.baseUrl() + "#" + candidate;
                String dom = runChrome(parent, chrome, url, candidate, guard.port);
                checkState(dom, candidate);
            }
        } catch (BuildFailureException failure) {
            throw failure;
        } catch (AppGenerationService.GenerationStoppedException cancelled) {
            throw cancelled;
        } catch (RuntimeException error) {
            if (parent.isCancelled()) throw new AppGenerationService.GenerationStoppedException();
            BuildFailureException failure =
                    environmentFailure(
                            "ENV_PAGE_CHECK_UNAVAILABLE",
                            "页面加载检查服务暂不可用，请确认 Chrome 可运行");
            failure.initCause(error);
            throw failure;
        } finally {
            if (guard != null) guard.close();
            if (server != null) server.close();
        }
    }

    private String runChrome(
            ProjectTask parent, String chrome, String url, String route, int proxyPort) {
        Path profile = null;
        Path output = null;
        Process process = null;
        try {
            profile = Files.createTempDirectory("appforge-page-check-");
            output = Files.createTempFile("appforge-page-check-", ".html");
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
                                    "--proxy-server=http://127.0.0.1:" + proxyPort,
                                    "--proxy-bypass-list=<-loopback>",
                                    "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1",
                                    "--disable-background-networking",
                                    "--js-flags=--max-old-space-size=256",
                                    "--renderer-process-limit=2",
                                    "--hide-scrollbars",
                                    "--window-size=1280,900",
                                    "--user-data-dir=" + profile,
                                    "--virtual-time-budget=" + VIRTUAL_TIME_MS,
                                    "--dump-dom",
                                    url));
            process =
                    new ProcessBuilder(command)
                            .redirectOutput(output.toFile())
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .start();
            Process active = process;
            parent.onCancel(
                    () -> {
                        destroy(active);
                    });
            boolean exited = process.waitFor(15, TimeUnit.SECONDS);
            if (!exited) {
                destroy(process);
                process.waitFor(3, TimeUnit.SECONDS);
                parent.check();
                throw environmentFailure(
                        "ENV_PAGE_CHECK_TIMEOUT", "页面加载检查超时：路由 #" + route);
            }
            parent.check();
            if (process.exitValue() != 0) {
                throw environmentFailure(
                        "ENV_PAGE_CHECK_UNAVAILABLE",
                        "页面加载检查服务无法运行 Chrome（退出码 " + process.exitValue() + "）");
            }
            return Files.readString(output, StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw environmentFailure(
                    "ENV_PAGE_CHECK_UNAVAILABLE", "页面加载检查服务暂不可用，请确认 Chrome 可运行");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AppGenerationService.GenerationStoppedException();
        } finally {
            destroy(process);
            deleteTree(profile);
            if (output != null)
                try {
                    Files.deleteIfExists(output);
                } catch (IOException ignored) {
                }
        }
    }

    private void checkState(String dom, String route) {
        Matcher matcher = PAGE_STATE.matcher(dom);
        if (!matcher.find()) {
            throw environmentFailure(
                    "ENV_PAGE_CHECK_UNAVAILABLE", "页面加载检查未返回渲染状态，请确认 Chrome 可运行");
        }
        try {
            String decoded = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
            JSONObject state = JSONUtil.parseObj(decoded);
            JSONArray errors = state.getJSONArray("errors");
            if (errors != null && !errors.isEmpty()) {
                throw sourceFailure(
                        "SOURCE_PAGE_SCRIPT_ERROR",
                        "页面加载检查失败：路由 #"
                                + route
                                + " 出现未捕获脚本异常："
                                + limit(Objects.toString(errors.get(0), ""), 360));
            }
            String ready = Objects.toString(state.getStr("ready"), "");
            String text = Objects.toString(state.getStr("text"), "").trim();
            int appChildren = state.getInt("appChildren", 0);
            if (!"complete".equalsIgnoreCase(ready) || (text.isEmpty() && appChildren == 0)) {
                throw sourceFailure(
                        "SOURCE_PAGE_LOAD_FAILED", "页面加载检查失败：路由 #" + route + " 未渲染出页面内容");
            }
        } catch (BuildFailureException failure) {
            throw failure;
        } catch (RuntimeException invalid) {
            throw environmentFailure(
                    "ENV_PAGE_CHECK_UNAVAILABLE", "页面加载检查返回了无法解析的页面状态");
        }
    }

    private String injectProbe(String html) {
        String script = "<script data-appforge-probe>" + PROBE_SCRIPT + "</script>";
        Matcher head = HEAD_OPEN.matcher(html);
        if (head.find()) {
            return html.substring(0, head.end()) + script + html.substring(head.end());
        }
        return script + html;
    }

    private String chromeBinary() {
        List<String> candidates = new ArrayList<>();
        candidates.add(configuredChromeBinary);
        if (coverProperties != null) candidates.add(coverProperties.getChromeBinary());
        candidates.add(System.getenv("APPFORGE_CHROME_BINARY"));
        candidates.add(System.getenv("CHROME_PATH"));
        candidates.addAll(
                List.of(
                        "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                        "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
                        "/usr/bin/google-chrome",
                        "/usr/bin/google-chrome-stable",
                        "/usr/bin/chromium",
                        "/usr/bin/chromium-browser",
                        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"));
        for (String candidate : candidates) {
            if (candidate != null
                    && !candidate.isBlank()
                    && Files.isRegularFile(Path.of(candidate))) return candidate;
        }
        return null;
    }

    /** 供单测验证路由提取，不启动浏览器。 */
    static List<String> routes(Map<String, String> sources) {
        LinkedHashSet<String> routes = new LinkedHashSet<>();
        routes.add("/");
        String router = sources.getOrDefault("src/router/index.js", "");
        Matcher matcher = ROUTE.matcher(router);
        while (matcher.find() && routes.size() < 12) {
            String path = matcher.group(1).trim();
            if (path.isEmpty()
                    || !path.startsWith("/")
                    || path.contains(":")
                    || path.contains("*")
                    || path.startsWith("//")) continue;
            routes.add(path);
        }
        return List.copyOf(routes);
    }

    static List<String> missingAssets(String index, Map<String, String> runtime) {
        LinkedHashSet<String> missing = new LinkedHashSet<>();
        Matcher matcher = ASSET.matcher(index);
        while (matcher.find()) {
            String raw = matcher.group(1).trim();
            if (raw.isBlank()
                    || raw.startsWith("data:")
                    || raw.startsWith("http://")
                    || raw.startsWith("https://")
                    || raw.startsWith("//")
                    || raw.startsWith("#")) continue;
            String clean = raw.split("[?#]", 2)[0];
            String resolved;
            try {
                resolved = URI.create("http://page.local/dist/index.html").resolve(clean).getPath();
            } catch (IllegalArgumentException invalid) {
                missing.add(raw);
                continue;
            }
            if (resolved == null || resolved.isBlank()) continue;
            if (resolved.startsWith("/")) resolved = resolved.substring(1);
            if (!runtime.containsKey(resolved)) missing.add(resolved);
        }
        return List.copyOf(missing);
    }

    private static BuildFailureException sourceFailure(String code, String message) {
        return new BuildFailureException(
                new GenerationFailure(
                        null,
                        "SOURCE",
                        code,
                        "PAGE_CHECK",
                        message,
                        null,
                        null,
                        null,
                        null,
                        false,
                        "请检查页面入口、路由或脚本运行错误后重试。"),
                null);
    }

    private static BuildFailureException environmentFailure(String code, String message) {
        return new BuildFailureException(
                new GenerationFailure(
                        null,
                        "ENVIRONMENT",
                        code,
                        "PAGE_CHECK",
                        message,
                        null,
                        null,
                        null,
                        null,
                        false,
                        "请确认 Chrome 可用于页面加载检查后重试。"),
                null);
    }

    private static void deleteTree(Path root) {
        if (root == null) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList())
                Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static void destroy(Process process) {
        if (process == null) return;
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (RuntimeException ignored) {
        }
        if (process.isAlive()) process.destroyForcibly();
    }

    private static String limit(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private static final class RuntimeServer implements AutoCloseable {
        private final HttpServer server;
        private final int port;

        private RuntimeServer(Map<String, String> runtime) {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext(
                        "/",
                        exchange -> {
                            try {
                                serve(exchange, runtime);
                            } finally {
                                exchange.close();
                            }
                        });
                server.start();
                port = server.getAddress().getPort();
            } catch (IOException error) {
                throw new IllegalStateException("无法启动页面检查临时服务", error);
            }
        }

        private static void serve(HttpExchange exchange, Map<String, String> runtime)
                throws IOException {
            String path = exchange.getRequestURI().getPath();
            if (path == null || path.isBlank() || "/".equals(path)) path = "/index.html";
            String key = path.startsWith("/") ? "dist" + path : "dist/" + path;
            String body = runtime.get(key);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", contentType(path));
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("Content-Security-Policy", PAGE_CSP);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }

        private static String contentType(String path) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".html")) return "text/html;charset=UTF-8";
            if (lower.endsWith(".js") || lower.endsWith(".mjs"))
                return "text/javascript;charset=UTF-8";
            if (lower.endsWith(".css")) return "text/css;charset=UTF-8";
            if (lower.endsWith(".json")) return "application/json;charset=UTF-8";
            if (lower.endsWith(".svg")) return "image/svg+xml";
            if (lower.endsWith(".txt")) return "text/plain;charset=UTF-8";
            return "application/octet-stream";
        }

        private String baseUrl() {
            return "http://127.0.0.1:" + port + "/index.html";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /**
     * 页面脚本只能经代理访问本次检查的临时服务。代理拒绝其他 loopback 端口、
     * 外部地址、CONNECT 和跳转目标；CSP 是第二层浏览器侧限制。
     */
    private static final class NetworkGuard implements AutoCloseable {
        private final HttpServer server;
        private final int port;
        private final int allowedPort;
        private final HttpClient client =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();

        private NetworkGuard(int allowedPort) {
            this.allowedPort = allowedPort;
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/", this::handle);
                server.start();
                port = server.getAddress().getPort();
            } catch (IOException error) {
                throw new IllegalStateException("无法启动页面检查网络隔离代理", error);
            }
        }

        private void handle(HttpExchange exchange) throws IOException {
            try {
                URI target = exchange.getRequestURI();
                int targetPort = target.getPort() == -1 ? 80 : target.getPort();
                boolean allowed =
                        "http".equalsIgnoreCase(target.getScheme())
                                && "127.0.0.1".equals(target.getHost())
                                && targetPort == allowedPort
                                && "GET".equals(exchange.getRequestMethod());
                if (!allowed) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                HttpRequest request =
                        HttpRequest.newBuilder(target)
                                .timeout(Duration.ofSeconds(10))
                                .GET()
                                .build();
                HttpResponse<byte[]> response =
                        client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                String contentType =
                        response.headers().firstValue("content-type").orElse("application/octet-stream");
                String csp = response.headers().firstValue("content-security-policy").orElse(PAGE_CSP);
                exchange.getResponseHeaders().set("Content-Type", contentType);
                exchange.getResponseHeaders().set("Content-Security-Policy", csp);
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                byte[] body = response.body();
                exchange.sendResponseHeaders(response.statusCode(), body.length == 0 ? -1 : body.length);
                if (body.length > 0) exchange.getResponseBody().write(body);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                exchange.sendResponseHeaders(503, -1);
            } catch (IOException | RuntimeException error) {
                try {
                    exchange.sendResponseHeaders(403, -1);
                } catch (IOException ignored) {
                }
            } finally {
                exchange.close();
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
