package com.yuelei.appforge.ai;

import com.yuelei.appforge.ai.credential.AiCredentialSource;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.List;
import java.util.Set;

/** 只包装使用用户 Key 的模型，把供应商异常转成不泄露密钥的用户提示。 */
final class UserChatModel implements ChatModel {
    private final ChatModel delegate;

    UserChatModel(ChatModel delegate) {
        this.delegate = delegate;
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        try {
            return delegate.chat(request);
        } catch (RuntimeException error) {
            throw ModelErrorTranslator.translate(error, AiCredentialSource.USER);
        }
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        try {
            return delegate.doChat(request);
        } catch (RuntimeException error) {
            throw ModelErrorTranslator.translate(error, AiCredentialSource.USER);
        }
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return delegate.defaultRequestParameters();
    }

    @Override
    public List<ChatModelListener> listeners() {
        return delegate.listeners();
    }

    @Override
    public ModelProvider provider() {
        return delegate.provider();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return delegate.supportedCapabilities();
    }
}
