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
        String text = redact(value);
        if (maxChars <= 0 || text.length() <= maxChars) return text;
        return "[日志已截断，仅保留末尾 " + maxChars + " 字符]\n"
                + text.substring(text.length() - maxChars);
    }
}
