package com.yuelei.appforge.workspace;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.controller.StaticResourceController;
import com.yuelei.appforge.controller.AppController;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.model.entity.User;
import com.yuelei.appforge.service.UserService;
import com.yuelei.appforge.workspace.vue.ProjectTask;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipInputStream;

class Week7WorkspaceConsistencyTest {
    @TempDir Path temp;

    private AppWorkspaceTest fixture() {
        var f = new AppWorkspaceTest();
        f.root = temp;
        f.setup();
        return f;
    }

    @Test
    void versionIdsAreStableAndBindPreviewAndDeployToTheChosenSnapshot() throws Exception {
        var f = fixture();
        f.snapshot("one", "<h1>v1</h1>");
        f.snapshot("two", "<h1>v2</h1>");
        var versions = f.workspace.versions(f.id, f.owner);
        assertEquals(2, versions.size());
        assertEquals(2, versions.stream().map(AppVersionVO::versionId).distinct().count());
        String v1 = versions.stream().filter(v -> v.version() == 1).findFirst().orElseThrow().versionId();
        String v2 = versions.stream().filter(v -> v.version() == 2).findFirst().orElseThrow().versionId();
        assertNotEquals(v1, v2);
        assertEquals("<h1>v1</h1>", f.workspace.filesByVersionId(f.id, v1).get("index.html"));
        assertEquals("<h1>v1</h1>", f.workspace.versionFiles(f.id, v1, f.owner).get("index.html"));
        assertEquals(2, f.workspace.requireApp(f.id).getCurrentVersion());

        StaticResourceController controller = new StaticResourceController();
        ReflectionTestUtils.setField(controller, "workspace", f.workspace);
        UserService users =
                (UserService)
                        Proxy.newProxyInstance(
                                UserService.class.getClassLoader(),
                                new Class[] {UserService.class},
                                (proxy, method, args) -> method.getName().equals("getLoginUser") ? f.owner : null);
        ReflectionTestUtils.setField(controller, "userService", users);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setParameter("versionId", v1);
        var preview = controller.getPreviewIndex(f.id, request);
        String html =
                new String(preview.getBody().getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(html.contains("<h1>v1</h1>"));
        assertFalse(html.contains("<h1>v2</h1>"));

        String key = f.workspace.deploy(f.id, v1, f.owner);
        assertEquals(1, f.workspace.requireApp(f.id).getDeployedVersion());
        assertTrue(
                new String(
                                controller.getDeployIndex(key, new MockHttpServletRequest())
                                        .getBody()
                                        .getInputStream()
                                        .readAllBytes(),
                                StandardCharsets.UTF_8)
                        .contains("<h1>v1</h1>"));

        AppController export = new AppController();
        ReflectionTestUtils.setField(export, "workspace", f.workspace);
        ReflectionTestUtils.setField(export, "userService", users);
        MockHttpServletRequest exportRequest = new MockHttpServletRequest();
        exportRequest.setParameter("versionId", v1);
        byte[] zip = export.downloadSource(f.id, exportRequest).getBody().getInputStream().readAllBytes();
        String exportedIndex = null;
        try (var stream = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                if ("index.html".equals(entry.getName())) {
                    exportedIndex = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                    break;
                }
            }
        }
        assertNotNull(exportedIndex);
        assertTrue(exportedIndex.contains("<h1>v1</h1>"));
    }

    @Test
    void committedVersionSurvivesAndOrphanVersionAndCandidateAreCleaned() throws Exception {
        var f = fixture();
        f.snapshot("one", "<h1>v1</h1>");
        f.store.writeCandidate(
                f.id, "partial", Map.of("index.html", "<h1>partial</h1>"));
        f.store.writeVersion(
                f.id, 2, Map.of("index.html", "<h1>orphan</h1>", "style.css", "", "script.js", ""));
        assertTrue(Files.exists(f.store.versionDir(f.id, 2)));

        f.workspace.cleanOrphanFiles();

        assertFalse(Files.exists(f.store.versionDir(f.id, 2)));
        assertFalse(Files.exists(f.root.resolve("code_candidates").resolve(String.valueOf(f.id))));
        assertEquals("<h1>v1</h1>", f.workspace.files(f.id, 1).get("index.html"));
        assertEquals(1, f.workspace.versions(f.id, f.owner).size());

        Path stale = temp.resolve("appforge-vue-stale");
        Files.createDirectories(stale);
        Path staleFile = Files.writeString(stale.resolve("partial.js"), "x");
        Files.setLastModifiedTime(stale.resolve("partial.js"), java.nio.file.attribute.FileTime.fromMillis(1));
        Files.setLastModifiedTime(stale, java.nio.file.attribute.FileTime.fromMillis(1));
        assertEquals(1, ProjectTask.cleanupStaleWorkspaces(temp, Duration.ofMinutes(30)));
        assertFalse(Files.exists(stale));
    }

    @Test
    void leaseAwareCommitRejectsWrongBaseVersionAndCancelFlag() {
        var f = fixture();
        f.snapshot("one", "<h1>v1</h1>");
        LocalDateTime now = f.jdbc.queryForObject("SELECT NOW()", LocalDateTime.class);
        f.jdbc.update(
                "UPDATE app SET generationStatus='GENERATING',generationToken='live',"
                        + "generationOwner='a',leaseGeneration=7,leaseUntil=?,cancelRequested=0,"
                        + "currentVersion=1 WHERE id=?",
                now.plusMinutes(1),
                f.id);
        Map<String, String> files =
                Map.of("index.html", "<h1>next</h1>", "style.css", "", "script.js", "");
        assertThrows(
                BusinessException.class,
                () -> f.workspace.complete(f.id, "live", 7, 0, files, "base changed"));
        f.jdbc.update("UPDATE app SET cancelRequested=1 WHERE id=?", f.id);
        assertThrows(
                BusinessException.class,
                () -> f.workspace.complete(f.id, "live", 7, 1, files, "cancelled"));
        f.jdbc.update("UPDATE app SET cancelRequested=0 WHERE id=?", f.id);
        assertEquals(2, f.workspace.complete(f.id, "live", 7, 1, files, "ok"));
        assertThrows(
                BusinessException.class,
                () -> f.workspace.complete(f.id, "live", 7, 1, files, "retry"));
        assertEquals(2, f.workspace.versions(f.id, f.owner).size());
    }

    @Test
    void expiredLeaseCanBeReclaimedButOldTaskCannotCommit() throws Exception {
        var f = fixture();
        var genA = f.generation(Flux.<String>never());
        ReflectionTestUtils.setField(genA, "leaseSeconds", 2L);
        var subA = genA.generate(f.workspace.requireApp(f.id), "first").subscribe();
        try {
            await(
                    () ->
                            "GENERATING".equals(f.workspace.requireApp(f.id).getGenerationStatus()),
                    5000);
            String tokenA = f.workspace.requireApp(f.id).getGenerationToken();
            long generationA = f.workspace.requireApp(f.id).getLeaseGeneration();
            f.jdbc.update(
                    "UPDATE app SET leaseUntil=? WHERE id=?",
                    LocalDateTime.now().minusSeconds(5),
                    f.id);
            var genB = f.generation(Flux.<String>never());
            ReflectionTestUtils.setField(genB, "leaseSeconds", 2L);
            var subB = genB.generate(f.workspace.requireApp(f.id), "second").subscribe();
            try {
                await(
                        () -> {
                            var a = f.workspace.requireApp(f.id);
                            return "GENERATING".equals(a.getGenerationStatus())
                                    && !tokenA.equals(a.getGenerationToken());
                        },
                        5000);
                assertNotEquals(tokenA, f.workspace.requireApp(f.id).getGenerationToken());
                assertThrows(
                        BusinessException.class,
                        () ->
                                f.workspace.complete(
                                        f.id,
                                        tokenA,
                                        generationA,
                                        0,
                                        Map.of(
                                                "index.html",
                                                "<h1>stale</h1>",
                                                "style.css",
                                                "",
                                                "script.js",
                                                ""),
                                        "stale"));
                assertEquals(0, f.workspace.versions(f.id, f.owner).size());
            } finally {
                genB.stop(f.id, f.owner);
                subB.dispose();
            }
        } finally {
            subA.dispose();
        }
    }

    @Test
    void cancelRequestedByAnotherInstanceStopsTheRunningGeneration() throws Exception {
        var f = fixture();
        var genA = f.generation(Flux.<String>never());
        ReflectionTestUtils.setField(genA, "leaseSeconds", 2L);
        var subA = genA.generate(f.workspace.requireApp(f.id), "long").subscribe();
        try {
            await(
                    () ->
                            "GENERATING".equals(f.workspace.requireApp(f.id).getGenerationStatus()),
                    5000);
            var genB = f.generation(Flux.<String>never());
            ReflectionTestUtils.setField(genB, "leaseSeconds", 2L);
            assertTrue(genB.stop(f.id, f.owner));
            await(
                    () -> "STOPPED".equals(f.workspace.requireApp(f.id).getGenerationStatus()),
                    8000);
            assertTrue(f.workspace.requireApp(f.id).getGenerationToken().isEmpty());
            assertEquals(0, f.workspace.versions(f.id, f.owner).size());
        } finally {
            subA.dispose();
        }
    }

    private static void await(java.util.function.BooleanSupplier condition, long timeoutMs)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(50);
        }
        assertTrue(condition.getAsBoolean(), "condition did not become true within timeout");
    }
}
