package com.yuelei.appforge.workspace.vue;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.workspace.GenerationMode;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

class ProjectTaskRepairPolicyTest {
    @Test
    void packageConfigAndTraversalAreRejectedBeforeAnyChange() {
        try (var task = repairTask("a".repeat(20), 3, 1000)) {
            task.directory();
            task.read("package.json");
            task.read("vite.config.js");
            assertThrows(BusinessException.class, () -> task.write("package.json", "{}"));
            assertTrue(task.repairPolicyViolated());
            assertTrue(task.repairChangedFiles().isEmpty());
            assertThrows(BusinessException.class, () -> task.write("vite.config.js", "{}"));
            assertThrows(
                    BusinessException.class,
                    () -> task.write("src/../escape.js", "escape"));
        }
    }

    @Test
    void sameLengthReplacementCountsOldAndNewCharacters() {
        try (var task = repairTask("a".repeat(20), 3, 20)) {
            task.directory();
            task.read("src/App.vue");
            assertThrows(BusinessException.class, () -> task.write("src/App.vue", "b".repeat(20)));
            assertTrue(task.repairPolicyViolated());
            assertEquals("a".repeat(20), task.diagnosticSource("src/App.vue"));
            assertEquals(0, task.repairChangedChars());
        }
    }

    @Test
    void distantSmallEditsDoNotChargeUnchangedLinesBetweenThem() {
        StringBuilder initial = new StringBuilder();
        for (int i = 0; i < 30; i++) initial.append("line ").append(i).append('\n');
        String after =
                initial.toString().replace("line 0\n", "line X\n").replace("line 29\n", "line Y\n");
        try (var task = repairTask(initial.toString(), 3, 1000)) {
            task.directory();
            task.read("src/App.vue");
            task.write("src/App.vue", after);
            assertTrue(task.repairChangedChars() > 0);
            assertTrue(
                    task.repairChangedChars() < 80,
                    "unchanged lines between two distant edits must not be charged: "
                            + task.repairChangedChars());
        }
    }

    @Test
    void deletionAndRenameConsumeFileAndCharacterBudgets() {
        try (var task = repairTask("a".repeat(20), 1, 1000)) {
            task.directory();
            task.read("src/extra.js");
            task.delete("src/extra.js");
            assertEquals(Set.of("src/extra.js"), task.repairChangedFiles());
            assertEquals("const extra = 1;".length(), task.repairChangedChars());
            assertNull(task.sourceSnapshot().get("src/extra.js"));
            assertThrows(
                    BusinessException.class,
                    () -> task.write("src/renamed.js", "const renamed = 1;"));
            assertTrue(task.repairPolicyViolated());
        }
        try (var task = repairTask("a".repeat(20), 3, 5)) {
            task.directory();
            task.read("src/extra.js");
            assertThrows(BusinessException.class, () -> task.delete("src/extra.js"));
            assertTrue(task.repairPolicyViolated());
            assertNotNull(task.sourceSnapshot().get("src/extra.js"));
        }
    }

    @Test
    void symlinkInsideWorkspaceCannotRedirectWritesOutside() throws Exception {
        Path outside = Files.createTempFile("appforge-repair-outside-", ".js");
        Files.writeString(outside, "outside");
        try (var task = repairTask("a".repeat(20), 3, 1000)) {
            Path root = (Path) ReflectionTestUtils.getField(task, "root");
            Path link = root.resolve("src/link.js");
            try {
                Files.createSymbolicLink(link, outside);
            } catch (UnsupportedOperationException | IOException | SecurityException unavailable) {
                org.junit.jupiter.api.Assumptions.assumeTrue(
                        false, "symbolic links are unavailable in this environment");
            }
            assertThrows(BusinessException.class, () -> task.write("src/link.js", "overwrite"));
            assertEquals("outside", Files.readString(outside));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    private static ProjectTask repairTask(String appVue, int maxFiles, int maxChars) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("package.json", VueProjectFiles.PACKAGE);
        files.put("vite.config.js", VueProjectFiles.CONFIG);
        files.put("index.html", "<!doctype html><html><body><div id='app'></div></body></html>");
        files.put("src/main.js", "import {createApp} from 'vue';createApp({}).mount('#app')");
        files.put("src/App.vue", appVue);
        files.put(
                "src/router/index.js",
                "import {createWebHashHistory} from 'vue-router';"
                        + "export default {history:createWebHashHistory(),routes:[]}");
        files.put("src/extra.js", "const extra = 1;");
        return new ProjectTask(
                files, event -> {}, event -> {}, GenerationMode.EDIT, true, maxFiles, maxChars);
    }
}
