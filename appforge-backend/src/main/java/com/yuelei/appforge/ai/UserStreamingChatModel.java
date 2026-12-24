package com.yuelei.appforge.ai;

import com.yuelei.appforge.ai.credential.AiCredentialSource;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.*;

import java.util.List;
import java.util.Set;

/** 包装用户 Key 的流式模型；异步 onError 也按凭据来源翻译。 */
final class UserStreamingChatModel implements StreamingChatModel {
    private final StreamingChatModel delegate;

    UserStreamingChatModel(StreamingChatModel delegate) {
        this.delegate = delegate;
    }

    @Override
    public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
        try {
            delegate.chat(request, new Handler(handler));
        } catch (RuntimeException error) {
            handler.onError(ModelErrorTranslator.translate(error, AiCredentialSource.USER));
        }
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        try {
            delegate.doChat(request, new Handler(handler));
        } catch (RuntimeException error) {
            handler.onError(ModelErrorTranslator.translate(error, AiCredentialSource.USER));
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

    private static final class Handler implements StreamingChatResponseHandler {
        private final StreamingChatResponseHandler delegate;

        Handler(StreamingChatResponseHandler delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onPartialResponse(String text) {
            delegate.onPartialResponse(text);
        }

        @Override
        public void onPartialResponse(PartialResponse text, PartialResponseContext context) {
            delegate.onPartialResponse(text, context);
        }

        @Override
        public void onPartialThinking(PartialThinking thinking) {
            delegate.onPartialThinking(thinking);
        }

        @Override
        public void onPartialThinking(
                PartialThinking thinking, PartialThinkingContext context) {
            delegate.onPartialThinking(thinking, context);
        }

        @Override
        public void onPartialToolCall(PartialToolCall call) {
            delegate.onPartialToolCall(call);
        }

        @Override
        public void onPartialToolCall(PartialToolCall call, PartialToolCallContext context) {
            delegate.onPartialToolCall(call, context);
        }

        @Override
        public void onCompleteToolCall(CompleteToolCall call) {
            delegate.onCompleteToolCall(call);
        }

        @Override
        public void onCompleteResponse(ChatResponse response) {
            delegate.onCompleteResponse(response);
        }

        @Override
        public void onError(Throwable error) {
            delegate.onError(ModelErrorTranslator.translate(error, AiCredentialSource.USER));
        }
    }
}
