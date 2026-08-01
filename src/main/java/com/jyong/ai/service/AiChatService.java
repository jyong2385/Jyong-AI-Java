package com.jyong.ai.service;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;

public interface AiChatService {
    ChatResponse chat(String message);

    /**
     * 流式生成文本；不支持流式能力的实现通过观察者返回稳定错误，避免破坏既有供应商实现。
     */
    default void chatStream(String message, ChatStreamObserver<ChatResponse> observer) {
        StreamCancellation cancellation = new StreamCancellation();
        observer.onSubscribe(cancellation);
        if (cancellation.isCancelled()) {
            observer.onError(new AiStreamError("CANCELLED", "请求已取消"));
            return;
        }
        observer.onError(new AiStreamError("STREAMING_NOT_SUPPORTED", "当前 AI 服务不支持流式输出"));
    }

    /** 根据调用方给出的 Java 类型生成并校验 JSON 结构化输出。 */
    default <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
        throw new InvalidStructuredOutputRequestException("当前 AI 服务不支持结构化输出");
    }

    /**
     * 流式生成结构化输出；只有完成聚合和校验后的类型对象会通过完成回调交付。
     */
    default <T> void chatStream(String message, Class<T> responseType,
                                ChatStreamObserver<StructuredChatResponse<T>> observer) {
        StreamCancellation cancellation = new StreamCancellation();
        try {
            observer.onSubscribe(cancellation);
            if (cancellation.isCancelled()) {
                observer.onError(new AiStreamError("CANCELLED", "请求已取消"));
                return;
            }
            observer.onError(new AiStreamError(
                    "STREAMING_NOT_SUPPORTED", "当前 AI 服务不支持流式输出"));
        } catch (RuntimeException ignored) {
            cancellation.cancel();
            // 默认能力没有上游资源；观察者断开后不再尝试第二次回调。
        }
    }
}
