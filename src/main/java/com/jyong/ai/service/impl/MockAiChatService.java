package com.jyong.ai.service.impl;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "ai.provider", havingValue = "mock", matchIfMissing = true)
public class MockAiChatService implements AiChatService {

    @Override
    public ChatResponse chat(String message) {
        return new ChatResponse("Mock AI 收到消息：" + message, "mock", "mock-model");
    }

    @Override
    public void chatStream(String message, ChatStreamObserver<ChatResponse> observer) {
        StreamCancellation cancellation = subscribe(observer);
        if (cancellation.isCancelled()) {
            notifyCancelled(observer);
            return;
        }
        try {
            ChatResponse response = chat(message);
            observer.onAttemptStart(1);
            if (cancellation.isCancelled()) {
                notifyCancelled(observer);
                return;
            }
            observer.onDelta(new ChatStreamChunk(
                    response.getContent(), response.getProvider(), response.getModel(), 1));
            if (cancellation.isCancelled()) {
                notifyCancelled(observer);
                return;
            }
            observer.onComplete(response);
        } catch (RuntimeException ignored) {
            cancellation.cancel();
            // 下游已停止消费时不补发第二个终态事件。
        }
    }

    @Override
    public <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
        try {
            // Mock 模式只用于本地演示：创建空 JavaBean，真实结构约束由 OpenAI-compatible 实现展示。
            return new StructuredChatResponse<>(
                    responseType.getDeclaredConstructor().newInstance(), "mock", "mock-model", 1);
        } catch (ReflectiveOperationException exception) {
            throw new InvalidStructuredOutputRequestException("Mock 模式无法创建目标返回类型", exception);
        }
    }

    @Override
    public <T> void chatStream(String message, Class<T> responseType,
                               ChatStreamObserver<StructuredChatResponse<T>> observer) {
        StreamCancellation cancellation = subscribe(observer);
        if (cancellation.isCancelled()) {
            notifyCancelled(observer);
            return;
        }
        try {
            observer.onAttemptStart(1);
            if (cancellation.isCancelled()) {
                notifyCancelled(observer);
                return;
            }
            observer.onComplete(chat(message, responseType));
        } catch (InvalidStructuredOutputRequestException exception) {
            cancellation.cancel();
            observer.onError(new AiStreamError(
                    "INVALID_STRUCTURED_OUTPUT_REQUEST", exception.getMessage()));
        } catch (RuntimeException ignored) {
            cancellation.cancel();
            // 观察者回调失败后只取消，不暴露异常或再次通知。
        }
    }

    private <T> StreamCancellation subscribe(ChatStreamObserver<T> observer) {
        StreamCancellation cancellation = new StreamCancellation();
        try {
            observer.onSubscribe(cancellation);
        } catch (RuntimeException ignored) {
            cancellation.cancel();
        }
        return cancellation;
    }

    private void notifyCancelled(ChatStreamObserver<?> observer) {
        try {
            observer.onError(new AiStreamError("CANCELLED", "请求已取消"));
        } catch (RuntimeException ignored) {
            // 取消已生效，错误回调失败时不能再次通知。
        }
    }
}
