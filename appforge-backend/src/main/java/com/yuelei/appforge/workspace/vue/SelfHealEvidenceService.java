package com.yuelei.appforge.workspace.vue;

import cn.hutool.json.JSONUtil;

import com.yuelei.appforge.workspace.error.GenerationFailure;
import com.yuelei.appforge.workspace.error.GenerationLogSanitizer;

import jakarta.annotation.Resource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 自愈中间轮次的内部证据：参与快照、结果快照、修改范围与错误指纹。 */
@Service
public class SelfHealEvidenceService {
    @Resource private JdbcTemplate jdbcTemplate;

    public String begin(
            String taskId,
            long appId,
            int round,
            String fingerprint,
            Map<String, String> inputSnapshot) {
        String attemptId = UUID.randomUUID().toString();
        jdbcTemplate.update(
                "INSERT INTO app_self_heal_attempt"
                        + "(attemptId,taskId,appId,roundNo,fingerprint,outcome,inputSnapshot,createTime)"
                        + " VALUES(?,?,?,?,?,?,?,?)",
                attemptId,
                taskId,
                appId,
                round,
                limit(GenerationLogSanitizer.redact(fingerprint), 512),
                "RUNNING",
                JSONUtil.toJsonStr(inputSnapshot == null ? Map.of() : inputSnapshot),
                LocalDateTime.now());
        return attemptId;
    }

    public void finish(
            String attemptId,
            String outcome,
            GenerationFailure failure,
            Map<String, String> resultSnapshot,
            Set<String> changedFiles,
            long changedChars,
            long durationMs,
            int outputTokens) {
        if (attemptId == null || attemptId.isBlank()) return;
        String files =
                changedFiles == null
                        ? ""
                        : changedFiles.stream().sorted().collect(Collectors.joining(","));
        jdbcTemplate.update(
                "UPDATE app_self_heal_attempt SET outcome=?,failureCode=?,failureMessage=?,"
                        + "resultSnapshot=?,changedFiles=?,changedChars=?,durationMs=?,"
                        + "outputTokens=? WHERE attemptId=?",
                limit(outcome, 32),
                failure == null ? null : limit(failure.code(), 64),
                failure == null
                        ? null
                        : limit(GenerationLogSanitizer.redact(failure.message()), 1024),
                resultSnapshot == null ? null : JSONUtil.toJsonStr(resultSnapshot),
                limit(files, 1024),
                (int) Math.min(Integer.MAX_VALUE, Math.max(0, changedChars)),
                Math.max(0, durationMs),
                Math.max(0, outputTokens),
                attemptId);
    }

    private static String limit(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
