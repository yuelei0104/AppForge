package com.yuelei.appforge.workspace;

import static org.junit.jupiter.api.Assertions.*;

import cn.hutool.json.JSONUtil;

import com.yuelei.appforge.ai.AiCodeGeneratorServiceFactory;
import com.yuelei.appforge.workspace.error.BuildFailureException;
import com.yuelei.appforge.workspace.vue.*;

import dev.langchain4j.http.client.spring.restclient.SpringRestClient;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/**
 * 显式启用的真实模型自愈验收：真实模型、真实 Docker 构建、真实 Chrome 页面检查。
 * 固定样本来自已审查的 vue-live-project.json，仅注入一处语法错误。
 */
class VueSelfHealLiveTest {
    private static final String IMAGE = "appforge-vue-builder:20.19.0";

    @Test
    @EnabledIfEnvironmentVariable(named = "APPFORGE_SELF_HEAL_LIVE_TEST", matches = "true")
    void realModelRepairsFixedSyntaxErrorAndCommitsVersion(@TempDir Path temp) throws Exception {
        String key = Objects.toString(System.getenv("APPFORGE_LIVE_MODEL_API_KEY"), "");
        String baseUrl =
                Objects.toString(System.getenv("APPFORGE_LIVE_MODEL_BASE_URL"), "https://api.deepseek.com");
        String modelName =
                Objects.toString(System.getenv("APPFORGE_LIVE_MODEL_MODEL_NAME"), "deepseek-flash");
        assertFalse(key.isBlank(), "live self-heal requires a model key");
        var model =
                OpenAiStreamingChatModel.builder()
                        .apiKey(key)
                        .baseUrl(baseUrl)
                        .modelName(modelName)
                        .maxTokens(8192)
                        .timeout(Duration.ofMinutes(2))
                        .logRequests(false)
                        .logResponses(false)
                        .httpClientBuilder(SpringRestClient.builder())
                        .build();

        Map<String, String> source;
        try (var input = getClass().getResourceAsStream("/vue-live-project.json")) {
            assertNotNull(input);
            source =
                    JSONUtil.toBean(
                            new String(input.readAllBytes(), StandardCharsets.UTF_8), Map.class);
        }
        Map<String, String> failedSource = new LinkedHashMap<>(source);
        String app = failedSource.get("src/App.vue");
        int script = app.indexOf("<script setup>");
        assertTrue(script >= 0);
        failedSource.put(
                "src/App.vue",
                app.substring(0, script + "<script setup>".length())
                        + "\nconst __self_heal_acceptance_broken = ;\n"
                        + app.substring(script + "<script setup>".length()));
        VueProjectFiles.validateSources(failedSource);

        var f = new AppWorkspaceTest();
        f.root = temp;
        f.setup();
        f.jdbc.update(
                "UPDATE app SET codeGenType='vue_project',generationStatus='GENERATING',"
                        + "generationToken='live' WHERE id=?",
                f.id);
        String taskId = "live-self-heal-" + UUID.randomUUID();

        var builder = new VueProjectBuilder();
        ReflectionTestUtils.setField(builder, "image", IMAGE);
        var original = new ProjectTask(Map.of(), event -> {});
        original.taskId(taskId);
        try {
            failedSource.forEach(original::write);
            BuildFailureException initial =
                    assertThrows(BuildFailureException.class, () -> builder.build(original));
            assertEquals("SOURCE", initial.failure().category());

            var evidence = new SelfHealEvidenceService();
            ReflectionTestUtils.setField(evidence, "jdbcTemplate", f.jdbc);
            var factory = new AiCodeGeneratorServiceFactory();
            ReflectionTestUtils.setField(factory, "streamingChatModel", model);
            var pageChecker = new VuePageChecker();
            String chrome = System.getenv("APPFORGE_PAGE_CHECK_CHROME");
            if (chrome != null && !chrome.isBlank())
                ReflectionTestUtils.setField(pageChecker, "configuredChromeBinary", chrome);
            var healer = new VueSelfHealer();
            ReflectionTestUtils.setField(healer, "factory", factory);
            ReflectionTestUtils.setField(healer, "builder", builder);
            ReflectionTestUtils.setField(healer, "pageChecker", pageChecker);
            ReflectionTestUtils.setField(healer, "evidence", evidence);

            String request = "请保持原有网站功能与视觉设计，只修复构建错误，让网站可以正常加载。";
            VueSelfHealer.SelfHealResult result =
                    healer.heal(f.id, original, request, initial, null);
            assertNotNull(result);
            assertTrue(result.rounds() >= 1 && result.rounds() <= 2);
            original.completeRepair(result.sources(), result.runtime());
            int version = f.workspace.complete(f.id, "live", original.result(), request);

            Path out = Path.of("target/self-heal-live-evidence");
            Files.createDirectories(out);
            Files.writeString(
                    out.resolve("before-sources.json"),
                    JSONUtil.toJsonPrettyStr(failedSource),
                    StandardCharsets.UTF_8);
            Files.writeString(
                    out.resolve("after-sources.json"),
                    JSONUtil.toJsonPrettyStr(result.sources()),
                    StandardCharsets.UTF_8);
            List<Map<String, Object>> attempts =
                    f.jdbc.queryForList(
                            "SELECT roundNo,outcome,changedFiles,changedChars,durationMs,outputTokens"
                                    + " FROM app_self_heal_attempt WHERE taskId=? ORDER BY roundNo",
                            taskId);
            long totalDuration =
                    attempts.stream()
                            .mapToLong(
                                    row ->
                                            row.get("DURATIONMS") instanceof Number n
                                                    ? n.longValue()
                                                    : 0)
                            .sum();
            long totalTokens =
                    attempts.stream()
                            .mapToLong(
                                    row ->
                                            row.get("OUTPUTTOKENS") instanceof Number n
                                                    ? n.longValue()
                                                    : 0)
                            .sum();
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("model", modelName);
            summary.put("taskId", taskId);
            summary.put("rounds", result.rounds());
            summary.put("totalDurationMs", totalDuration);
            summary.put("totalOutputTokens", totalTokens);
            summary.put("attempts", attempts);
            summary.put("version", version);
            summary.put("currentVersion", f.workspace.requireApp(f.id).getCurrentVersion());
            summary.put(
                    "generationStatus",
                    f.workspace.requireApp(f.id).getGenerationStatus());
            summary.put("initialError", initial.failure().code());
            Files.writeString(
                    out.resolve("summary.json"),
                    JSONUtil.toJsonPrettyStr(summary),
                    StandardCharsets.UTF_8);
            System.out.println(
                    "SELF_HEAL_LIVE_VERIFIED rounds="
                            + result.rounds()
                            + " durationMs="
                            + totalDuration
                            + " outputTokens="
                            + totalTokens
                            + " version="
                            + version);
        } finally {
            original.close();
        }
    }
}
