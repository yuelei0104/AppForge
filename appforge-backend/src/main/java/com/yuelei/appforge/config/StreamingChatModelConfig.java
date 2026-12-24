package com.yuelei.appforge.config;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.exception.ErrorCode;
import com.yuelei.appforge.monitor.AiModelMonitorListener;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;

import java.util.List;

@Configuration
@ConfigurationProperties(prefix = "langchain4j.open-ai.streaming-chat-model")
@Data
public class StreamingChatModelConfig {

    private String baseUrl;

    private String apiKey;

    private String modelName;

    private Integer maxTokens;

    private Double temperature;

    private boolean logRequests;

    private boolean logResponses;

    @Resource
    private AiModelMonitorListener aiModelMonitorListener;

    /**
     * 构建本次调用的模型；传入用户 Key 时关闭请求/响应日志，避免凭据进入日志。
     */
    public StreamingChatModel build(String apiKeyOverride) {
        boolean userKey = apiKeyOverride != null && !apiKeyOverride.isBlank();
        String effectiveKey = userKey ? apiKeyOverride : apiKey;
        if (effectiveKey == null || effectiveKey.isBlank())
            throw new BusinessException(
                    ErrorCode.AI_CREDENTIAL_CONFIG_ERROR, "平台模型 API Key 未配置");
        return OpenAiStreamingChatModel.builder()
                .httpClientBuilder(StreamingHttpClientConfig.builder())
                .apiKey(effectiveKey)
                .baseUrl(baseUrl)
                .modelName(modelName)
                .maxTokens(maxTokens)
                .temperature(temperature)
                .logRequests(!userKey && logRequests)
                .logResponses(!userKey && logResponses)
                .listeners(List.of(aiModelMonitorListener))
                .build();
    }

    @Bean
    @Scope("prototype")
    public StreamingChatModel streamingChatModelPrototype() {
        return build(null);
    }
}
