package com.yuelei.appforge.workspace.error;

import java.util.regex.Pattern;

/** 构建日志和错误片段进入持久化或接口前统一脱敏。 */
public final class GenerationLogSanitizer {
    private static final Pattern API_KEY = Pattern.compile("(?i)\\bsk-[a-z0-9_-]{12,}");
    private static final Pattern BEARER = Pattern.compile("(?i)(\\bbearer\\s+)[a-z0-9._~+/=-]{12,}");
    private static final Pattern SECRET_VALUE =
            Pattern.compile(
                    "(?i)((?:api[_-]?key|access[_-]?token|secret|password)\\s*[=:]\\s*[\"']?)([^\\s\"'&,;]+)");
    private static final Pattern AUTHORIZATION =
            Pattern.compile("(?i)(authorization\\s*:\\s*)([^\\r\\n]+)");
    private static final Pattern URL_USERINFO =
            Pattern.compile("(https?://)([^\\s/@:]+):([^\\s/@]+)@");
    private static final Pattern ANSI =
            Pattern.compile("\\x1B(?:\\[[0-?]*[ -/]*[@-~]|[@-_])");
    private static final Pattern CONTROL =
            Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    private GenerationLogSanitizer() {}

    public static String redact(String value) {
        if (value == null) return "";
        String text = API_KEY.matcher(value).replaceAll("[REDACTED]");
        text = BEARER.matcher(text).replaceAll("$1[REDACTED]");
        text = SECRET_VALUE.matcher(text).replaceAll("$1[REDACTED]");
        text = AUTHORIZATION.matcher(text).replaceAll("$1[REDACTED]");
        text = URL_USERINFO.matcher(text).replaceAll("$1[REDACTED]@");
        return text;
    }

    /** 保留日志尾部，因为构建器最终报错通常出现在末尾；长度按 Java 字符计。 */
    public static String tail(String value, int maxChars) {
        String text = cleanLog(value);
        if (maxChars <= 0 || text.length() <= maxChars) return text;
        return "[日志已截断，仅保留末尾 " + maxChars + " 字符]\n"
                + text.substring(text.length() - maxChars);
    }

    /** 日志行结构保留；仅移除 ANSI/控制序列并脱敏。源码片段不调用此方法。 */
    public static String cleanLog(String value) {
        if (value == null) return "";
        return redact(CONTROL.matcher(ANSI.matcher(value).replaceAll("")).replaceAll(""));
    }

    /** 写入单行日志或结构化错误字段时，把换行和控制字符编码成可见转义。 */
    public static String escapeForLog(String value) {
        if (value == null) return "";
        String text = cleanLog(value);
        StringBuilder escaped = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f)
                        escaped.append(String.format("\\u%04x", (int) c));
                    else escaped.append(c);
                }
            }
        }
        return escaped.toString();
    }
}
