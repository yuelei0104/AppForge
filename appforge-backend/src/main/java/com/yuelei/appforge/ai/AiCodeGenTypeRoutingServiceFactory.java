package com.yuelei.appforge.ai;

import com.yuelei.appforge.ai.credential.AiCredential;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import jakarta.annotation.Resource;
import com.yuelei.appforge.utils.SpringContextUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/**
 * AI代码生成类型路由服务工厂
 *
 * @author yuelei
 */

@Slf4j
@Configuration
@DependsOn("springContextUtil")
public class AiCodeGenTypeRoutingServiceFactory {

    @jakarta.annotation.Resource private AiModelFactory aiModelFactory;

    /**
     * 创建AI代码生成类型路由服务实例
     */
    public AiCodeGenTypeRoutingService createAiCodeGenTypeRoutingService() {
        // 动态获取多例的路由 ChatModel，支持并发
        ChatModel chatModel = SpringContextUtil.getBean("routingChatModelPrototype", ChatModel.class);
        return AiServices.builder(AiCodeGenTypeRoutingService.class)
            .chatModel(chatModel)
                .build();
    }

    /** 用户 BYOK 任务按凭据构建路由模型；平台兜底继续使用原多例 Bean。 */
    public AiCodeGenTypeRoutingService createAiCodeGenTypeRoutingService(AiCredential credential) {
        if (credential == null || !credential.usesProviderModel())
            return createAiCodeGenTypeRoutingService();
        if (aiModelFactory == null) throw new IllegalStateException("模型工厂未初始化");
        return AiServices.builder(AiCodeGenTypeRoutingService.class)
                .chatModel(
                        aiModelFactory.routingModel(
                                credential.provider(), credential.apiKey()))
                .build();
    }

    /**
     * 默认提供一个 Bean
     */
    @Bean
    public AiCodeGenTypeRoutingService aiCodeGenTypeRoutingService() {
        return createAiCodeGenTypeRoutingService();
    }
}
