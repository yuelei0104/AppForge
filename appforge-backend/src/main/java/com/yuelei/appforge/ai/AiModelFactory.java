package com.yuelei.appforge.ai;

import com.yuelei.appforge.ai.credential.AiCredentialSource;
import com.yuelei.appforge.ai.credential.AiProvider;
import com.yuelei.appforge.ai.credential.AiProviderCatalog;
import com.yuelei.appforge.config.ReasoningStreamingChatModelConfig;
import com.yuelei.appforge.config.RoutingAiModelConfig;
import com.yuelei.appforge.config.StreamingChatModelConfig;
import com.yuelei.appforge.config.StreamingHttpClientConfig;
import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.model.enums.CodeGenTypeEnum;

import dev.langchain4j.http.client.jdk.JdkHttpClient;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;

import jakarta.annotation.Resource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** 用户 Key 与多 Provider 平台兜底的模型客户端工厂；DeepSeek 平台路径继续使用旧共享 Bean。 */
@Component
public class AiModelFactory {
    @Value("${langchain4j.open-ai.chat-model.base-url:https://api.deepseek.com}")
    private String chatBaseUrl;

    @Value("${langchain4j.open-ai.chat-model.model-name:deepseek-flash}")
    private String chatModelName;

    @Value("${langchain4j.open-ai.chat-model.api-key:}")
    private String platformChatKey;

    @Resource private StreamingChatModelConfig streamingConfig;
    @Resource private ReasoningStreamingChatModelConfig reasoningConfig;
    @Resource private RoutingAiModelConfig routingConfig;
    @Resource private AiProviderCatalog catalog;

    /** 兼容旧调用：默认 DeepSeek。 */
    public ChatModel chatModel(String apiKey) {
        return chatModel(AiProvider.DEEPSEEK, apiKey);
    }

    public ChatModel chatModel(String provider, String apiKey) {
        if (AiProvider.DEEPSEEK.equals(provider)) {
            return new UserChatModel(
                    OpenAiChatModel.builder()
                            .httpClientBuilder(
                                    JdkHttpClient.builder()
                                            .connectTimeout(Duration.ofSeconds(30)))
                            .baseUrl(chatBaseUrl)
                            .apiKey(requireKey(apiKey))
                            .modelName(chatModelName)
                            .reasoningEffort("none")
                            .logRequests(false)
                            .logResponses(false)
                            .timeout(Duration.ofSeconds(90))
                            .maxRetries(3)
                            .build());
        }
        AiProviderCatalog.Definition definition = catalog.require(provider);
        return new UserChatModel(
                OpenAiChatModel.builder()
                        .httpClientBuilder(
                                JdkHttpClient.builder()
                                        .connectTimeout(Duration.ofSeconds(30)))
                        .baseUrl(definition.baseUrl())
                        .apiKey(requireKey(apiKey))
                        .modelName(definition.modelName())
                        .logRequests(false)
                        .logResponses(false)
                        .timeout(Duration.ofSeconds(90))
                        .maxRetries(3)
                        .build());
    }

    /** 兼容旧调用：默认 DeepSeek。 */
    public ChatModel routingModel(String apiKey) {
        return routingModel(AiProvider.DEEPSEEK, apiKey);
    }

    public ChatModel routingModel(String provider, String apiKey) {
        if (AiProvider.DEEPSEEK.equals(provider)) {
            return new UserChatModel(routingConfig.build(requireKey(apiKey)));
        }
        return chatModel(provider, apiKey);
    }

    /** 兼容旧调用：默认 DeepSeek。 */
    public StreamingChatModel streamingModel(CodeGenTypeEnum type, String apiKey) {
        return streamingModel(type, AiProvider.DEEPSEEK, apiKey);
    }

    public StreamingChatModel streamingModel(
            CodeGenTypeEnum type, String provider, String apiKey) {
        if (type == null)
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "代码生成类型不能为空");
        if (AiProvider.DEEPSEEK.equals(provider)) {
            StreamingChatModel model =
                    switch (type) {
                        case VUE_PROJECT -> reasoningConfig.build(requireKey(apiKey));
                        case HTML, MULTI_FILE -> streamingConfig.build(requireKey(apiKey));
                    };
            return new UserStreamingChatModel(model);
        }
        AiProviderCatalog.Definition definition = catalog.require(provider);
        StreamingChatModel model =
                OpenAiStreamingChatModel.builder()
                        .httpClientBuilder(StreamingHttpClientConfig.builder())
                        .baseUrl(definition.baseUrl())
                        .apiKey(requireKey(apiKey))
                        .modelName(definition.modelName())
                        .maxTokens(definition.streamingMaxTokens())
                        .logRequests(false)
                        .logResponses(false)
                        .build();
        return new UserStreamingChatModel(model);
    }

    public boolean platformKeysConfigured() {
        return platformKeysConfigured(AiProvider.DEEPSEEK);
    }

    public boolean platformKeysConfigured(String provider) {
        if (AiProvider.DEEPSEEK.equals(provider)) {
            return notBlank(platformChatKey)
                    && notBlank(streamingConfig.getApiKey())
                    && notBlank(reasoningConfig.getApiKey())
                    && notBlank(routingConfig.getApiKey())
                    && notBlank(chatBaseUrl)
                    && notBlank(chatModelName);
        }
        AiProviderCatalog.Definition definition = catalog.require(provider);
        return notBlank(definition.platformApiKey())
                && notBlank(definition.baseUrl())
                && notBlank(definition.modelName());
    }

    public String platformApiKey(String provider) {
        if (AiProvider.DEEPSEEK.equals(provider)) return null;
        return catalog.require(provider).platformApiKey();
    }

    public String chatModelName() {
        return chatModelName;
    }

    public String chatModelName(String provider) {
        if (AiProvider.DEEPSEEK.equals(provider)) return chatModelName;
        return catalog.require(provider).modelName();
    }

    /** 兼容旧调用：默认 DeepSeek。 */
    public TestResult testConnection(String apiKey) {
        return testConnection(AiProvider.DEEPSEEK, apiKey);
    }

    public TestResult testConnection(String provider, String apiKey) {
        try {
            String key = requireKey(apiKey);
            OpenAiChatModel.OpenAiChatModelBuilder builder =
                    OpenAiChatModel.builder()
                            .httpClientBuilder(
                                    JdkHttpClient.builder()
                                            .connectTimeout(Duration.ofSeconds(5)))
                            .apiKey(key)
                            .modelName(
                                    AiProvider.DEEPSEEK.equals(provider)
                                            ? chatModelName
                                            : catalog.require(provider).modelName())
                            .maxTokens(16)
                            .logRequests(false)
                            .logResponses(false)
                            .timeout(Duration.ofSeconds(15))
                            .maxRetries(0);
            if (AiProvider.DEEPSEEK.equals(provider)) {
                builder.baseUrl(chatBaseUrl).reasoningEffort("none");
            } else {
                builder.baseUrl(catalog.require(provider).baseUrl());
            }
            builder.build().chat("只回复 OK");
            return new TestResult(true, "连接成功");
        } catch (BusinessException error) {
            return new TestResult(false, error.getMessage());
        } catch (RuntimeException error) {
            BusinessException translated =
                    ModelErrorTranslator.translate(error, AiCredentialSource.USER);
            return new TestResult(false, translated.getMessage());
        }
    }

    public record TestResult(boolean ok, String message) {}

    private static String requireKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank())
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_REQUIRED, "尚未配置模型 API Key");
        return apiKey.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
