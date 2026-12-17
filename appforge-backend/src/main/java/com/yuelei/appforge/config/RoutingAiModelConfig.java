package com.yuelei.appforge.config;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import dev.langchain4j.http.client.jdk.JdkHttpClient;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;

import java.time.Duration;

@Configuration
@ConfigurationProperties(prefix = "langchain4j.open-ai.routing-chat-model")
@Data
public class RoutingAiModelConfig {

    private String baseUrl;

    private String apiKey;

    private String modelName;

    private Integer maxTokens;

    private Double temperature;

    private Boolean logRequests = false;

    private Boolean logResponses = false;

    public ChatModel build(String apiKeyOverride) {
        boolean userKey = apiKeyOverride != null && !apiKeyOverride.isBlank();
        String effectiveKey = userKey ? apiKeyOverride : apiKey;
        if (effectiveKey == null || effectiveKey.isBlank())
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "平台模型 API Key 未配置");
        return OpenAiChatModel.builder()
                .httpClientBuilder(
                        JdkHttpClient.builder().connectTimeout(Duration.ofSeconds(30)))
                .apiKey(effectiveKey)
                .modelName(modelName)
                .baseUrl(baseUrl)
                .maxTokens(maxTokens)
                .temperature(temperature)
                .logRequests(!userKey && Boolean.TRUE.equals(logRequests))
                .logResponses(!userKey && Boolean.TRUE.equals(logResponses))
                .timeout(Duration.ofSeconds(90))
                .build();
    }

    /**
     * 创建用于路由判断的ChatModel
     */
    @Bean
    @Scope("prototype")
    public ChatModel routingChatModelPrototype() {
        return build(null);
    }
}
