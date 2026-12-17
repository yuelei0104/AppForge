package com.yuelei.appforge.ai.credential;

import java.util.List;

/** 当前 BYOK 支持的模型 Provider。 */
public final class AiProvider {
    public static final String DEEPSEEK = "deepseek";
    public static final String QWEN = "qwen";
    public static final String OPENAI = "openai";
    public static final List<String> ORDER = List.of(DEEPSEEK, QWEN, OPENAI);

    private AiProvider() {}

    public static boolean supported(String provider) {
        return provider != null && ORDER.contains(provider);
    }

    public static String label(String provider) {
        return switch (provider == null ? "" : provider) {
            case DEEPSEEK -> "DeepSeek";
            case QWEN -> "千问";
            case OPENAI -> "OpenAI";
            default -> provider;
        };
    }
}
