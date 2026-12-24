package com.yuelei.appforge.workspace;

/** 仅传递操作基本信息，不向浏览器流式发送工具参数和文件内容。 */
public record GenerationProgress(
        String id,
        String operation,
        String path,
        String state,
        String message,
        Integer addedLines,
        Integer removedLines,
        String diff) {
    public GenerationProgress(String id, String operation, String path, String state, String message) {
        this(id, operation, path, state, message, null, null, null);
    }

    /** Hutool 的 Bean 序列化不识别 record 访问器，显式提供 SSE 字段。 */
    public java.util.Map<String, String> toMap() {
        java.util.Map<String, String> result =
                new java.util.LinkedHashMap<>(
                        java.util.Map.of(
                                "id",
                                id,
                                "operation",
                                operation,
                                "path",
                                java.util.Objects.toString(path, ""),
                                "state",
                                state,
                                "message",
                                message));
        if (addedLines != null) result.put("addedLines", String.valueOf(addedLines));
        if (removedLines != null) result.put("removedLines", String.valueOf(removedLines));
        if (diff != null) result.put("diff", diff);
        return result;
    }

    /** SSE 紧凑字段，减少每次工具调用的 JSON 体积；前端做兼容解析。 */
    public java.util.Map<String, String> toSseMap() {
        java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
        result.put("i", id);
        result.put("o", operation);
        result.put("p", java.util.Objects.toString(path, ""));
        result.put("s", state);
        result.put("m", message);
        if (addedLines != null) result.put("a", String.valueOf(addedLines));
        if (removedLines != null) result.put("d", String.valueOf(removedLines));
        if (diff != null) result.put("f", diff);
        return result;
    }
}
