package com.yuelei.appforge.workspace.vue;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.yuelei.appforge.workspace.error.BuildFailureException;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class VuePageCheckerTest {
    @Test
    void extractsLiteralRoutesAndSkipsDynamicOrWildcardRoutes() {
        Map<String, String> sources =
                Map.of(
                        "src/router/index.js",
                        "routes:[{path:'/'},{path:'/about'},{path:'/stats'},"
                                + "{path:'/user/:id'},{path:'/:pathMatch(.*)*'}]");
        assertEquals(List.of("/", "/about", "/stats"), VuePageChecker.routes(sources));
    }

    @Test
    void checksEntryAssetReferencesBeforeOpeningBrowser() {
        Map<String, String> runtime =
                new LinkedHashMap<>(
                        Map.of(
                                "dist/index.html", "ok",
                                "dist/assets/main.js", "console.log(1)",
                                "dist/assets/main.css", "body{}"));
        String index =
                "<!doctype html><link rel='stylesheet' href='./assets/main.css'>"
                        + "<script type='module' src='./assets/main.js'></script>";
        assertTrue(VuePageChecker.missingAssets(index, runtime).isEmpty());
        assertTrue(
                VuePageChecker.missingAssets(
                                index + "<img src='./assets/missing.png'>", runtime)
                        .contains("dist/assets/missing.png"));
    }

    @Test
    void headlessPageCheckAcceptsRenderedEntryAndCatchesUncaughtScriptErrors() {
        assumeTrue("1".equals(System.getenv("APPFORGE_PAGE_CHECK_TEST")));
        var checker = new VuePageChecker();
        ReflectionTestUtils.setField(checker, "browserMode", "host");
        String chrome = System.getenv("APPFORGE_PAGE_CHECK_CHROME");
        assumeTrue(chrome != null && Files.isRegularFile(Path.of(chrome)));
        ReflectionTestUtils.setField(checker, "configuredChromeBinary", chrome);
        Map<String, String> sources =
                Map.of(
                        "src/router/index.js",
                        "const routes=[{path:'/'},{path:'/about'}];"
                                + "createRouter({history:createWebHashHistory(),routes})");

        Map<String, String> good =
                Map.of(
                        "dist/index.html",
                        "<!doctype html><html><body><div id='app'></div>"
                                + "<script type='module' src='./assets/main.js'></script></body></html>",
                        "dist/assets/main.js",
                        "document.querySelector('#app').textContent='ready';");
        try (var parent = new ProjectTask(sources, event -> {})) {
            assertDoesNotThrow(() -> checker.check(parent, sources, good));
        }

        Map<String, String> broken =
                Map.of(
                        "dist/index.html", good.get("dist/index.html"),
                        "dist/assets/main.js", "throw new Error('page boom');");
        try (var parent = new ProjectTask(sources, event -> {})) {
            BuildFailureException error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> checker.check(parent, sources, broken));
            assertEquals("SOURCE_PAGE_SCRIPT_ERROR", error.failure().code());
            assertTrue(error.failure().message().contains("page boom"));
        }

        Map<String, String> routeBroken =
                Map.of(
                        "dist/index.html", good.get("dist/index.html"),
                        "dist/assets/main.js",
                        "if(location.hash==='#/about') throw new Error('about boom');"
                                + "document.querySelector('#app').textContent='ready';");
        try (var parent = new ProjectTask(sources, event -> {})) {
            BuildFailureException error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> checker.check(parent, sources, routeBroken));
            assertEquals("SOURCE_PAGE_SCRIPT_ERROR", error.failure().code());
            assertTrue(error.failure().message().contains("#/about"));
            assertTrue(error.failure().message().contains("about boom"));
        }
    }

    @Test
    void headlessPageCheckBlocksLoopbackAndRedirectTargetsWithCanaryProof() throws Exception {
        assumeTrue("1".equals(System.getenv("APPFORGE_PAGE_CHECK_TEST")));
        var checker = new VuePageChecker();
        ReflectionTestUtils.setField(checker, "browserMode", "host");
        String chrome = System.getenv("APPFORGE_PAGE_CHECK_CHROME");
        assumeTrue(chrome != null && Files.isRegularFile(Path.of(chrome)));
        ReflectionTestUtils.setField(checker, "configuredChromeBinary", chrome);
        AtomicInteger hits = new AtomicInteger();
        HttpServer canary = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        canary.createContext(
                "/redirect",
                exchange -> {
                    hits.incrementAndGet();
                    exchange.getResponseHeaders().set("Location", "/secret");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        canary.createContext(
                "/secret",
                exchange -> {
                    hits.incrementAndGet();
                    byte[] body = "SECRET".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        canary.start();
        try {
            int port = canary.getAddress().getPort();
            Map<String, String> sources =
                    Map.of(
                            "src/router/index.js",
                            "const routes=[{path:'/'}];createRouter({routes})");
            Map<String, String> runtime =
                    Map.of(
                            "dist/index.html",
                            "<!doctype html><html><body><div id='app'></div>"
                                    + "<script type='module' src='./assets/main.js'></script></body></html>",
                            "dist/assets/main.js",
                            "fetch('http://127.0.0.1:"
                                    + port
                                    + "/redirect').catch(()=>{});"
                                    + "new Image().src='http://127.0.0.1:"
                                    + port
                                    + "/secret';"
                                    + "setTimeout(()=>{document.querySelector('#app').textContent='ready'},100);");
            try (var parent = new ProjectTask(sources, event -> {})) {
                assertDoesNotThrow(() -> checker.check(parent, sources, runtime));
            }
            assertEquals(0, hits.get(), "probe request must not reach another loopback port");
        } finally {
            canary.stop(0);
        }
    }
}
