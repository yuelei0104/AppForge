package com.yuelei.appforge.workspace.error;

import jakarta.annotation.Resource;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 保存失败任务的脱敏诊断、截断日志和完整日志。
 *
 * <p>完整日志独立保留并自动过期；错误结构只保存用户可展示的字段。
 */
@Service
@Slf4j
public class GenerationErrorService {
    @Resource private JdbcTemplate jdbcTemplate;

    @Value("${appforge.generation-error.log-retention-days:7}")
    private long logRetentionDays = 7;

    @Value("${appforge.generation-error.max-log-chars:500000}")
    private int maxLogChars = 500_000;

    @Value("${appforge.generation-error.excerpt-chars:12000}")
    private int excerptChars = 12_000;

    /** 在任务工作区关闭前调用，返回实际保存的脱敏结构，供 SSE 与错误消息复用。 */
    public GenerationFailure persist(
            String taskId,
            long appId,
            long userId,
            GenerationFailure input,
            String rawLog) {
        if (taskId == null || taskId.isBlank() || input == null) return input;
        String safeMessage = limit(GenerationLogSanitizer.escapeForLog(input.message()), 1024);
        if (safeMessage.isBlank()) safeMessage = "暂未识别的构建错误";
        String safeCategory =
                input.category() == null || input.category().isBlank()
                        ? "UNKNOWN"
                        : input.category();
        String safeCode =
                input.code() == null || input.code().isBlank()
                        ? "BUILD_UNKNOWN"
                        : input.code();
        String safeStage =
                input.stage() == null || input.stage().isBlank() ? "BUILD" : input.stage();
        GenerationFailure failure =
                new GenerationFailure(
                        taskId,
                        safeCategory,
                        safeCode,
                        safeStage,
                        safeMessage,
                        limit(input.file(), 512),
                        input.line(),
                        input.column(),
                        input.snippet() == null ? null : limit(input.snippet(), 2000),
                        input.retryable(),
                        limit(input.suggestion(), 1024));

        LocalDateTime now = LocalDateTime.now();
        String fullLog =
                rawLog == null || rawLog.isBlank()
                        ? null
                        : GenerationLogSanitizer.tail(rawLog, maxLogChars);
        String excerpt =
                rawLog == null || rawLog.isBlank()
                        ? null
                        : GenerationLogSanitizer.tail(rawLog, excerptChars);
        jdbcTemplate.update("DELETE FROM app_generation_error_log WHERE taskId=?", taskId);
        jdbcTemplate.update("DELETE FROM app_generation_error WHERE taskId=?", taskId);
        jdbcTemplate.update(
                "INSERT INTO app_generation_error"
                        + "(taskId,appId,userId,category,code,stage,message,file,lineNumber,"
                        + "columnNumber,snippet,retryable,suggestion,logExcerpt,createTime)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                taskId,
                appId,
                userId,
                failure.category(),
                failure.code(),
                failure.stage(),
                failure.message(),
                failure.file(),
                failure.line(),
                failure.column(),
                failure.snippet(),
                failure.retryable(),
                failure.suggestion(),
                excerpt,
                now);
        if (fullLog != null) {
            jdbcTemplate.update(
                    "INSERT INTO app_generation_error_log"
                            + "(taskId,appId,log,createTime,expiresAt) VALUES(?,?,?,?,?)",
                    taskId,
                    appId,
                    fullLog,
                    now,
                    now.plusDays(Math.max(1, logRetentionDays)));
        }
        return failure;
    }

    public GenerationFailure latest(long appId) {
        List<GenerationFailure> rows =
                jdbcTemplate.query(
                        "SELECT taskId,category,code,stage,message,file,lineNumber,columnNumber,"
                                + "snippet,retryable,suggestion FROM app_generation_error"
                                + " WHERE appId=? ORDER BY id DESC LIMIT 1",
                        (rs, rowNum) ->
                                new GenerationFailure(
                                        rs.getString("taskId"),
                                        rs.getString("category"),
                                        rs.getString("code"),
                                        rs.getString("stage"),
                                        rs.getString("message"),
                                        rs.getString("file"),
                                        number(rs.getObject("lineNumber")),
                                        number(rs.getObject("columnNumber")),
                                        rs.getString("snippet"),
                                        rs.getBoolean("retryable"),
                                        rs.getString("suggestion")),
                        appId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public String fullLog(long appId, String taskId) {
        if (taskId == null || taskId.isBlank()) return null;
        List<String> rows =
                jdbcTemplate.query(
                        "SELECT log FROM app_generation_error_log"
                                + " WHERE appId=? AND taskId=? AND expiresAt > ?",
                        (rs, rowNum) -> rs.getString("log"),
                        appId,
                        taskId,
                        LocalDateTime.now());
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 60_000)
    public void cleanupExpiredLogs() {
        try {
            int deleted =
                    jdbcTemplate.update(
                            "DELETE FROM app_generation_error_log WHERE expiresAt < ?",
                            LocalDateTime.now());
            if (deleted > 0) log.info("已清理过期构建日志数量={}", deleted);
        } catch (RuntimeException error) {
            log.warn("清理过期构建日志失败", error);
        }
    }

    private static Integer number(Object value) {
        if (value == null) return null;
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.valueOf(value.toString());
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String limit(String value, int max) {
        if (value == null) return null;
        String safe = GenerationLogSanitizer.redact(value);
        if (safe.length() <= max) return safe;
        return safe.substring(0, Math.max(0, max - 1)) + "…";
    }
}
