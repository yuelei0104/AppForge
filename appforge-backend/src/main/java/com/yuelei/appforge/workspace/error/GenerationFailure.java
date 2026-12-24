package com.yuelei.appforge.workspace.error;

import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次生成失败的结构化诊断。源码定位只来自失败任务的当前工作区。
 *
 * <p>日志正文不放在这个结构里：前端只拿用户可读的脱敏原因；完整日志通过单独的受限记录保存。
 */
public record GenerationFailure(
        String taskId,
        String category,
        String code,
        String stage,
        String message,
        String file,
        Integer line,
        Integer column,
        String snippet,
        boolean retryable,
        String suggestion) {

    public GenerationFailure withTaskId(String id) {
        return new GenerationFailure(
                id,
                category,
                code,
                stage,
                message,
                file,
                line,
                column,
                snippet,
                retryable,
                suggestion);
    }

    public GenerationFailure withTaskIdIfMissing(String id) {
        return taskId == null || taskId.isBlank() ? withTaskId(id) : this;
    }

    public static String categoryLabel(String category) {
        return switch (Objects.toString(category, "")) {
            case "SOURCE" -> "源码错误";
            case "DEPENDENCY" -> "依赖错误";
            case "MODEL" -> "模型错误";
            case "ENVIRONMENT" -> "环境错误";
            default -> "暂未识别的构建错误";
        };
    }

    /** Hutool 的 JSONUtil 不识别 Java record 的属性，SSE 传输使用显式字段映射。 */
    public Map<String, Object> toMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("taskId", taskId);
        result.put("category", category);
        result.put("code", code);
        result.put("stage", stage);
        result.put("message", message);
        result.put("file", file);
        result.put("line", line);
        result.put("column", column);
        result.put("snippet", snippet);
        result.put("retryable", retryable);
        result.put("suggestion", suggestion);
        return result;
    }
}
