package com.yuelei.appforge.workspace.vue;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class DockerPageCheckTest {
    @Test
    void commandLimitsEntireProcessTreeAndExposesOnlyOneReadOnlyArtifact() {
        var command = new DockerPageCheck().command(Path.of("/tmp/page input.json"), "appforge-test");
        for (var option : Map.of("--network", "none", "--memory", "512m", "--memory-swap", "512m",
                "--cpus", "1", "--pids-limit", "128", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--user", "10001:10001").entrySet()) {
            assertEquals(option.getValue(), command.get(command.indexOf(option.getKey()) + 1));
        }
        assertTrue(command.containsAll(List.of("--rm", "--init", "--read-only", "--pull=never")));
        String mount = command.get(command.indexOf("--mount") + 1);
        assertTrue(mount.endsWith("target=/input.json,readonly"));
        assertFalse(String.join(" ", command).contains("docker.sock"));
        assertFalse(command.contains("--privileged"));
        assertFalse(command.contains("--env"));
        assertEquals("/input.json", command.getLast());
    }

    @Test
    void invalidImageAndAmbiguousMountPathAreRejected() {
        var browser = new DockerPageCheck();
        ReflectionTestUtils.setField(browser, "image", "bad image --privileged");
        assertThrows(BuildFailureException.class, () -> browser.command(Path.of("input.json"), "test"));
        ReflectionTestUtils.setField(browser, "image", "appforge-page-check:1");
        assertThrows(BuildFailureException.class, () -> browser.command(Path.of("bad,path.json"), "test"));
    }

    @Test
    void defaultCheckerUsesIsolatedWorkerAndKeepsProbeBeforeApplicationScripts() {
        var checker = new VuePageChecker();
        List<String> routes = new ArrayList<>();
        var browser = new DockerPageCheck() {
            @Override public String render(ProjectTask task, Map<String, String> runtime, String route, String csp) {
                assertTrue(runtime.get("dist/index.html").indexOf("data-appforge-probe")
                        < runtime.get("dist/index.html").indexOf("src='./assets/main.js'"));
                assertTrue(csp.contains("connect-src 'self'"));
                routes.add(route);
                return dom("{\"errors\":[],\"ready\":\"complete\",\"text\":\"ready\",\"appChildren\":1}");
            }
        };
        ReflectionTestUtils.setField(checker, "isolatedBrowser", browser);
        Map<String, String> sources = Map.of("src/router/index.js", "[{path:'/'},{path:'/about'}]");
        try (var task = new ProjectTask(sources, event -> {})) {
            checker.check(task, sources, runtime("document.querySelector('#app').textContent='ok'"));
        }
        assertEquals(List.of("/", "/about"), routes);
    }

    @Test
    void unavailableSandboxDoesNotRunHostBrowserOrBecomeASourceError() {
        var checker = new VuePageChecker();
        var failure = new com.yuelei.appforge.workspace.error.GenerationFailure(null, "ENVIRONMENT",
                "ENV_PAGE_CHECK_UNAVAILABLE", "PAGE_CHECK", "sandbox unavailable", null, null,
                null, null, true, "retry");
        ReflectionTestUtils.setField(checker, "isolatedBrowser", new DockerPageCheck() {
            @Override public String render(ProjectTask task, Map<String, String> runtime, String route, String csp) {
                throw new BuildFailureException(failure, null);
            }
        });
        try (var task = new ProjectTask(Map.of(), event -> {})) {
            var error = assertThrows(BuildFailureException.class,
                    () -> checker.check(task, Map.of(), runtime("")));
            assertEquals("ENVIRONMENT", error.failure().category());
            assertEquals("ENV_PAGE_CHECK_UNAVAILABLE", error.failure().code());
        }
    }

    @Test
    void realSandboxChecksRenderingExceptionsAndHostLoopbackCanary() throws Exception {
        assumeTrue("true".equals(System.getenv("APPFORGE_PAGE_CHECK_DOCKER_TEST")));
        var checker = new VuePageChecker();
        var browser = new DockerPageCheck();
        String image = System.getenv("APPFORGE_PAGE_CHECK_IMAGE");
        if (image != null && !image.isBlank()) ReflectionTestUtils.setField(browser, "image", image);
        ReflectionTestUtils.setField(checker, "isolatedBrowser", browser);
        var hits = new AtomicInteger();
        Map<String, String> sources = Map.of("src/router/index.js", "[{path:'/'},{path:'/about'}]");
        var canary = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        canary.createContext("/secret", exchange -> {
            hits.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close();
        });
        canary.start();
        try {
            String script = "fetch('http://127.0.0.1:" + canary.getAddress().getPort()
                    + "/secret').catch(()=>{});document.querySelector('#app').textContent='ready';";
            try (var task = new ProjectTask(sources, event -> {})) {
                checker.check(task, sources, runtime(script));
            }
            assertEquals(0, hits.get(), "Host service must receive no container browser request");
            try (var task = new ProjectTask(sources, event -> {})) {
                var error = assertThrows(BuildFailureException.class,
                        () -> checker.check(task, sources, runtime("document.querySelector('#app').textContent='ready';"
                                + "if(location.hash==='#/about')throw new Error('page boom')")));
                assertEquals("SOURCE_PAGE_SCRIPT_ERROR", error.failure().code());
                assertTrue(error.failure().message().contains("#/about"));
            }
        } finally { canary.stop(0); }
    }

    private static String dom(String state) {
        return "<html data-appforge-state=\"" + URLEncoder.encode(state, StandardCharsets.UTF_8) + "\"></html>";
    }

    private static Map<String, String> runtime(String script) {
        return Map.of("dist/index.html", "<!doctype html><html><head></head><body><div id='app'></div>"
                        + "<script type='module' src='./assets/main.js'></script></body></html>",
                "dist/assets/main.js", script);
    }
}
