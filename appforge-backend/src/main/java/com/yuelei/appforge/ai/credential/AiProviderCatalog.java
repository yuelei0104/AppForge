package com.yuelei.appforge.ai.credential;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/** Provider 清单与平台固定模型配置；用户只填写 Key，不填写地址或模型名。 */
@Component
public class AiProviderCatalog {
    public record Definition(
            String id,
            String label,
            String baseUrl,
            String modelName,
            int streamingMaxTokens,
            boolean platformFallbackSupported,
            String platformApiKey) {}

    @Value("${langchain4j.open-ai.chat-model.base-url:https://api.deepseek.com}")
    private String deepseekBaseUrl;

    @Value("${langchain4j.open-ai.chat-model.model-name:deepseek-flash}")
    private String deepseekModelName;

    @Value("${appforge.byok.providers.qwen.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}")
    private String qwenBaseUrl;

    @Value("${appforge.byok.providers.qwen.model-name:qwen-plus}")
    private String qwenModelName;

    @Value("${appforge.byok.providers.qwen.streaming-max-tokens:8192}")
    private int qwenStreamingMaxTokens;

    @Value("${appforge.byok.providers.qwen.platform-api-key:}")
    private String qwenPlatformApiKey;

    @Value("${appforge.byok.providers.openai.base-url:https://api.openai.com/v1}")
    private String openaiBaseUrl;

    @Value("${appforge.byok.providers.openai.model-name:gpt-4o-mini}")
    private String openaiModelName;

    @Value("${appforge.byok.providers.openai.streaming-max-tokens:8192}")
    private int openaiStreamingMaxTokens;

    @Value("${appforge.byok.providers.openai.platform-api-key:}")
    private String openaiPlatformApiKey;

    public List<Definition> all() {
        return AiProvider.ORDER.stream().map(this::definition).toList();
    }

    public Definition get(String provider) {
        if (!AiProvider.supported(provider)) return null;
        return definition(provider);
    }

    public Definition require(String provider) {
        Definition definition = get(provider);
        if (definition == null) {
            throw new BusinessException(
                    ErrorCode.PARAMS_ERROR, "不支持的模型 Provider：" + provider);
        }
        return definition;
    }

    public String label(String provider) {
        return AiProvider.label(provider);
    }

    public String modelName(String provider) {
        return require(provider).modelName();
    }

    public boolean platformFallbackSupported(String provider) {
        return AiProvider.supported(provider);
    }

    public String platformApiKey(String provider) {
        return require(provider).platformApiKey();
    }

    private Definition definition(String provider) {
        return switch (provider) {
            case AiProvider.DEEPSEEK ->
                    new Definition(
                            AiProvider.DEEPSEEK,
                            AiProvider.label(AiProvider.DEEPSEEK),
                            deepseekBaseUrl,
                            deepseekModelName,
                            8192,
                            true,
                            null);
            case AiProvider.QWEN ->
                    new Definition(
                            AiProvider.QWEN,
                            AiProvider.label(AiProvider.QWEN),
                            qwenBaseUrl,
                            qwenModelName,
                            qwenStreamingMaxTokens,
                            true,
                            qwenPlatformApiKey);
            case AiProvider.OPENAI ->
                    new Definition(
                            AiProvider.OPENAI,
                            AiProvider.label(AiProvider.OPENAI),
                            openaiBaseUrl,
                            openaiModelName,
                            openaiStreamingMaxTokens,
                            true,
                            openaiPlatformApiKey);
            default -> null;
        };
    }
}
