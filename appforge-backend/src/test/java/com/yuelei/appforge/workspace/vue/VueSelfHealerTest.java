package com.yuelei.appforge.workspace.vue;

import static org.junit.jupiter.api.Assertions.*;

import com.yuelei.appforge.ai.credential.AiCredential;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.workspace.AppGenerationService;
import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.yuelei.appforge.workspace.error.GenerationFailure;
import com.yuelei.appforge.workspace.error.BuildLogParser;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.nio.charset.StandardCharsets;

class VueSelfHealerTest {
    JdbcTemplate jdbc;
    SelfHealEvidenceService evidence;
    String taskId = "task-self-heal-test";

    @BeforeEach
    void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute(
                "CREATE TABLE app_self_heal_attempt(attemptId varchar(36) primary key,"
                        + "taskId varchar(64),appId bigint,roundNo int,fingerprint varchar(512),"
                        + "outcome varchar(32),failureCode varchar(64),failureMessage varchar(1024),"
                        + "changedFiles varchar(1024),changedChars int,durationMs bigint,"
                        + "outputTokens int,inputSnapshot text,"
                        + "resultSnapshot text,createTime timestamp)");
        evidence = new SelfHealEvidenceService();
        ReflectionTestUtils.setField(evidence, "jdbcTemplate", jdbc);
    }

    @Test
    void repairsInTwoRoundsAndRecordsInputAndResultSnapshots() {
        var builder = new FakeBuilder();
        builder.failures.add(failure("SOURCE_COMPILE_ERROR", "Vue 源码编译失败", "src/App.vue"));
        var page = new FakePageChecker();
        var healer = healer(builder, page);
        healer.requests.add(writeApp("round-one"));
        healer.requests.add(writeApp("fixed"));
        try (var original = original()) {
            var result = healer.heal(11L, original, "原始需求", initialError(), null);
            assertEquals(2, result.rounds());
            assertTrue(result.sources().get("src/App.vue").contains("fixed"));
            assertTrue(result.runtime().containsKey("dist/index.html"));
        }
        assertEquals(2, builder.calls);
        assertEquals(1, page.calls);
        assertEquals("REPAIR_FAILED", outcome(1));
        assertEquals("REPAIRED", outcome(2));
        assertEquals(
                12,
                jdbc.queryForObject(
                        "SELECT outputTokens FROM app_self_heal_attempt WHERE roundNo=2",
                        Integer.class));
        assertTrue(
                jdbc.queryForObject(
                                "SELECT durationMs FROM app_self_heal_attempt WHERE roundNo=2",
                                Long.class)
                        >= 0);
        assertSnapshot(1, "broken initial");
        assertSnapshot(2, "round-one");
        String firstResult =
                jdbc.queryForObject(
                        "SELECT resultSnapshot FROM app_self_heal_attempt WHERE roundNo=1",
                        String.class);
        assertTrue(firstResult.contains("round-one"));
    }

    @Test
    void sameFingerprintStopsBeforeSecondRound() {
        var builder = new FakeBuilder();
        builder.failures.add(initialError());
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(writeApp("still broken"));
        try (var original = original()) {
            var error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertEquals("SOURCE_SYNTAX_ERROR", error.failure().code());
        }
        assertEquals(1, builder.calls);
        assertEquals(1, healer.requests.size());
        assertEquals("SAME_ERROR_STOP", outcome(1));
    }

    @Test
    void nonSourceErrorAfterRepairStopsAndDoesNotEnterNextRound() {
        var builder = new FakeBuilder();
        builder.failures.add(
                new BuildFailureException(
                        new GenerationFailure(
                                null,
                                "DEPENDENCY",
                                "DEPENDENCY_MISSING",
                                "BUILD",
                                "工程引用了未安装的依赖：lodash",
                                null,
                                null,
                                null,
                                null,
                                false,
                                "当前模板不支持新增依赖，请移除该包"),
                        "Rollup failed to resolve import lodash"));
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(writeApp("fixed but missing dependency"));
        try (var original = original()) {
            var error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertEquals("DEPENDENCY", error.failure().category());
        }
        assertEquals(1, builder.calls);
        assertEquals(1, healer.requests.size());
        assertEquals("NON_SOURCE_STOP", outcome(1));
    }

    @Test
    void configuredRoundsAreHardCappedAtTwoAndBudgetIsVisibleInEvidence() {
        var builder = new FakeBuilder();
        builder.failures.add(failure("SOURCE_COMPILE_ERROR", "Vue 源码编译失败", "src/App.vue"));
        builder.failures.add(failure("SOURCE_SYNTAX_ERROR", "Vue 源码存在语法错误", "src/other.js"));
        var healer = healer(builder, new FakePageChecker());
        ReflectionTestUtils.setField(healer, "maxRounds", 5);
        healer.requests.add(writeApp("first attempt"));
        healer.requests.add(writeApp("second attempt"));
        try (var original = original()) {
            var error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertEquals("src/other.js", error.failure().file());
        }
        assertEquals(2, builder.calls);
        assertEquals(2, healer.requests.size());
        assertEquals("REPAIR_FAILED", outcome(1));
        assertEquals("ROUND_LIMIT", outcome(2));
    }

    @Test
    void policyRejectedModificationIsNotBuiltOrRetried() {
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(
                task -> {
                    task.directory();
                    task.read("package.json");
                    task.write("package.json", "{}");
                });
        try (var original = original()) {
            var error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertEquals("SOURCE_SYNTAX_ERROR", error.failure().code());
        }
        assertEquals(0, builder.calls);
        assertEquals(1, healer.requests.size());
        assertEquals("POLICY_REJECTED", outcome(1));
    }

    @Test
    void pageCheckFailureBlocksCommitAndCanBeRepairedInSecondRound() {
        var builder = new FakeBuilder();
        var page = new FakePageChecker();
        page.failures.add(
                new BuildFailureException(
                        new GenerationFailure(
                                null,
                                "SOURCE",
                                "SOURCE_PAGE_SCRIPT_ERROR",
                                "PAGE_CHECK",
                                "页面加载检查失败：路由 #/ 出现未捕获脚本异常：boom",
                                null,
                                null,
                                null,
                                null,
                                false,
                                "请检查页面脚本后重试。"),
                        null));
        var healer = healer(builder, page);
        healer.requests.add(writeApp("page still broken"));
        healer.requests.add(writeApp("page fixed"));
        try (var original = original()) {
            var result = healer.heal(11L, original, "原始需求", initialError(), null);
            assertEquals(2, result.rounds());
        }
        assertEquals(2, builder.calls);
        assertEquals(2, page.calls);
        assertEquals("REPAIR_FAILED", outcome(1));
        assertEquals("REPAIRED", outcome(2));
    }

    @Test
    void noChangeStopsWithoutBuilding() {
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(task -> {});
        try (var original = original()) {
            assertThrows(
                    BuildFailureException.class,
                    () -> healer.heal(11L, original, "原始需求", initialError(), null));
        }
        assertEquals(0, builder.calls);
        assertEquals("NO_CHANGE", outcome(1));
    }

    @Test
    void cancellationStopsBlockingRepairAndRecordsCancelledEvidence() throws Exception {
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        var started = new CountDownLatch(1);
        healer.requests.add(
                task -> {
                    writeApp("fixed later").accept(task);
                    started.countDown();
                    while (true) {
                        task.check();
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AppGenerationService.GenerationStoppedException();
                        }
                    }
                });
        var executor = Executors.newSingleThreadExecutor();
        try (var original = original()) {
            var future =
                    executor.submit(
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            original.cancel();
            var error =
                    assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
            assertInstanceOf(
                    AppGenerationService.GenerationStoppedException.class, error.getCause());
        } finally {
            executor.shutdownNow();
        }
        assertEquals(0, builder.calls);
        assertEquals("CANCELLED", outcome(1));
    }

    @Test
    void lateModelResultAfterCancellationIsDiscardedWithoutBuilding() throws Exception {
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        healer.requests.add(
                task -> {
                    writeApp("late result").accept(task);
                    started.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS))
                            throw new IllegalStateException("test release missing");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AppGenerationService.GenerationStoppedException();
                    }
                });
        var executor = Executors.newSingleThreadExecutor();
        try (var original = original()) {
            var future =
                    executor.submit(
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            original.cancel();
            release.countDown();
            var error =
                    assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
            assertInstanceOf(
                    AppGenerationService.GenerationStoppedException.class, error.getCause());
        } finally {
            executor.shutdownNow();
        }
        assertEquals(0, builder.calls);
        assertEquals("CANCELLED", outcome(1));
    }

    @Test
    void evidenceDatabaseFailureDoesNotMaskTheActualRepairFailure() {
        var builder = new FakeBuilder();
        builder.failures.add(failure("SOURCE_COMPILE_ERROR", "Vue 源码编译失败", "src/App.vue"));
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(writeApp("still broken"));
        var brokenEvidence =
                new SelfHealEvidenceService() {
                    @Override
                    public String begin(
                            String taskId,
                            long appId,
                            int round,
                            String fingerprint,
                            Map<String, String> inputSnapshot) {
                        throw new IllegalStateException("evidence database unavailable");
                    }

                    @Override
                    public void finish(
                            String attemptId,
                            String outcome,
                            GenerationFailure failure,
                            Map<String, String> resultSnapshot,
                            Set<String> changedFiles,
                            long changedChars,
                            long durationMs,
                            int outputTokens) {
                        throw new IllegalStateException("evidence database unavailable");
                    }
                };
        ReflectionTestUtils.setField(healer, "evidence", brokenEvidence);
        ReflectionTestUtils.setField(healer, "maxRounds", 1);
        try (var original = original()) {
            var error =
                    assertThrows(
                            BuildFailureException.class,
                            () -> healer.heal(11L, original, "原始需求", initialError(), null));
            assertEquals("SOURCE_COMPILE_ERROR", error.failure().code());
            assertFalse(error.getMessage().contains("evidence database"));
        }
        assertEquals(1, builder.calls);
    }

    @Test
    void repoTaskPolicyLimitsFileCountAndChangeSizeBeforeMutation() {
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(
                task -> {
                    task.directory();
                    task.read("src/App.vue");
                    task.write("src/App.vue", "x".repeat(500));
                });
        ReflectionTestUtils.setField(healer, "maxChangedChars", 100);
        try (var original = original()) {
            assertThrows(
                    BuildFailureException.class,
                    () -> healer.heal(11L, original, "原始需求", initialError(), null));
        }
        assertEquals(0, builder.calls);
        assertEquals("POLICY_REJECTED", outcome(1));

        jdbc.update("DELETE FROM app_self_heal_attempt");
        var builder2 = new FakeBuilder();
        var healer2 = healer(builder2, new FakePageChecker());
        healer2.requests.add(
                task -> {
                    task.directory();
                    task.read("src/App.vue");
                    task.write("src/App.vue", "small change");
                    task.read("src/main.js");
                    task.write("src/main.js", "another change");
                });
        ReflectionTestUtils.setField(healer2, "maxChangedFiles", 1);
        try (var original = original()) {
            assertThrows(
                    BuildFailureException.class,
                    () -> healer2.heal(11L, original, "原始需求", initialError(), null));
        }
        assertEquals(0, builder2.calls);
        assertEquals("POLICY_REJECTED", outcome(1));
    }

    @Test
    void fixedParserFailureAndFailedWorkspaceSnapshotEnterTheRepairFlow() throws Exception {
        Map<String, String> failedSources =
                new LinkedHashMap<>(source("<script setup>const broken = ;</script>"));
        failedSources.put(
                "src/pages/HomePage.vue",
                "x\n".repeat(15) + "const broken = ;\n" + "<template><div /></template>\n");
        var builder = new FakeBuilder();
        var healer = healer(builder, new FakePageChecker());
        healer.requests.add(task -> {});
        String log;
        try (var stream =
                getClass().getResourceAsStream("/generation-errors/vue-syntax.txt")) {
            assertNotNull(stream);
            log = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var original = new ProjectTask(failedSources, event -> {})) {
            original.taskId(taskId);
            GenerationFailure parsed =
                    BuildLogParser.parse(log, original, "appforge-vue-builder:20.19.0");
            assertEquals("src/pages/HomePage.vue", parsed.file());
            assertEquals(16, parsed.line());
            var initial = new BuildFailureException(parsed, log);
            assertThrows(
                    BuildFailureException.class,
                    () -> healer.heal(11L, original, "原始需求", initial, null));
            assertEquals("src/pages/HomePage.vue", healer.lastFailure.file());
            assertEquals(16, healer.lastFailure.line());
            assertTrue(healer.lastFailure.snippet().contains("const broken = ;"));
            assertTrue(healer.lastRawLog.contains("SyntaxError"));
            assertTrue(healer.lastTaskSnapshot.get("src/pages/HomePage.vue").contains("const broken = ;"));
            assertEquals("NO_CHANGE", outcome(1));
            String snapshot =
                    jdbc.queryForObject(
                            "SELECT inputSnapshot FROM app_self_heal_attempt WHERE roundNo=1",
                            String.class);
            assertTrue(snapshot.contains("src/pages/HomePage.vue"));
            assertTrue(snapshot.contains("const broken = ;"));
        }
        assertEquals(0, builder.calls);
    }

    @Test
    void fingerprintUsesCodeFileAndNormalizedReasonNotLineNumbers() {
        GenerationFailure first =
                new GenerationFailure(
                        null, "SOURCE", "SOURCE_SYNTAX_ERROR", "BUILD", "Unexpected token at 12:34",
                        "src/App.vue", 12, 3, null, false, "fix");
        GenerationFailure second =
                new GenerationFailure(
                        null, "SOURCE", "SOURCE_SYNTAX_ERROR", "BUILD", " unexpected   token at 99:7 ",
                        "src/App.vue", 99, 9, null, false, "fix");
        assertEquals(VueSelfHealer.fingerprint(first), VueSelfHealer.fingerprint(second));
        assertEquals(
                "SOURCE_SYNTAX_ERROR|src/App.vue|unexpected token at line:col",
                VueSelfHealer.fingerprint(first));
        assertTrue(
                VueSelfHealer.fingerprint(
                                new GenerationFailure(
                                        null,
                                        "DEPENDENCY",
                                        "DEPENDENCY_MISSING",
                                        "BUILD",
                                        "missing",
                                        null,
                                        null,
                                        null,
                                        null,
                                        false,
                                        "fix"))
                        .isEmpty());
    }

    private TestHealer healer(FakeBuilder builder, FakePageChecker page) {
        var healer = new TestHealer();
        ReflectionTestUtils.setField(healer, "builder", builder);
        ReflectionTestUtils.setField(healer, "pageChecker", page);
        ReflectionTestUtils.setField(healer, "evidence", evidence);
        return healer;
    }

    private ProjectTask original() {
        var task = new ProjectTask(source("broken initial"), event -> {});
        task.taskId(taskId);
        return task;
    }

    private BuildFailureException initialError() {
        return failure("SOURCE_SYNTAX_ERROR", "Vue 源码存在语法错误", "src/App.vue");
    }

    private static BuildFailureException failure(String code, String message, String file) {
        return new BuildFailureException(
                new GenerationFailure(
                        null,
                        "SOURCE",
                        code,
                        "BUILD",
                        message,
                        file,
                        2,
                        1,
                        "broken",
                        false,
                        "请检查源码后重试"),
                "Vite failure log");
    }

    private static Consumer<ProjectTask> writeApp(String marker) {
        return task -> {
            task.directory();
            task.read("src/App.vue");
            task.write(
                    "src/App.vue",
                    "<script setup>\nconst marker = '" + marker + "'\n</script>\n<template><div /></template>");
        };
    }

    private static Map<String, String> source(String appVue) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("package.json", VueProjectFiles.PACKAGE);
        files.put("vite.config.js", VueProjectFiles.CONFIG);
        files.put("index.html", "<!doctype html><html><body><div id='app'></div></body></html>");
        files.put("src/main.js", "import {createApp} from 'vue';import App from './App.vue';createApp(App).mount('#app')");
        files.put("src/App.vue", appVue);
        files.put(
                "src/router/index.js",
                "import {createRouter,createWebHashHistory} from 'vue-router';"
                        + "export default createRouter({history:createWebHashHistory(),routes:[]})");
        return files;
    }

    private String outcome(int round) {
        return jdbc.queryForObject(
                "SELECT outcome FROM app_self_heal_attempt WHERE taskId=? AND roundNo=?",
                String.class,
                taskId,
                round);
    }

    private void assertSnapshot(int round, String marker) {
        String snapshot =
                jdbc.queryForObject(
                        "SELECT inputSnapshot FROM app_self_heal_attempt WHERE roundNo=?", String.class, round);
        assertTrue(snapshot.contains(marker));
    }

    private static final class FakeBuilder extends VueProjectBuilder {
        final List<RuntimeException> failures = new ArrayList<>();
        int calls;

        @Override
        public Map<String, String> build(ProjectTask task) {
            calls++;
            task.seal();
            if (calls <= failures.size()) throw failures.get(calls - 1);
            return Map.of(
                    "dist/index.html", "<!doctype html><html><body><div id='app'>ok</div></body></html>",
                    "dist/assets/main.js", "console.log('ok')",
                    "dist/assets/main.css", "body{color:#222}");
        }
    }

    private static final class FakePageChecker extends VuePageChecker {
        final List<RuntimeException> failures = new ArrayList<>();
        int calls;

        @Override
        public void check(
                ProjectTask parent, Map<String, String> sources, Map<String, String> runtime) {
            calls++;
            parent.check();
            if (calls <= failures.size()) throw failures.get(calls - 1);
        }
    }

    private static class TestHealer extends VueSelfHealer {
        final List<Consumer<ProjectTask>> requests = new ArrayList<>();
        int calls;
        GenerationFailure lastFailure;
        String lastRawLog;
        Map<String, String> lastTaskSnapshot;

        @Override
        protected int requestRepair(
                ProjectTask task,
                String request,
                AiCredential credential,
                int round,
                GenerationFailure failure,
                String rawLog) {
            if (calls >= requests.size()) throw new IllegalStateException("unexpected repair call");
            lastFailure = failure;
            lastRawLog = rawLog;
            lastTaskSnapshot = task.sourceSnapshot();
            requests.get(calls++).accept(task);
            return 12;
        }
    }
}
