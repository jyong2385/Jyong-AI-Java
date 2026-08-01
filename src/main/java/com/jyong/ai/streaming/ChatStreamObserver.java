package com.jyong.ai.streaming;

import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;

/**
 * 接收聊天流生命周期事件的调用方协议。
 *
 * <p>实现方必须保存 {@link #onSubscribe(StreamCancellation)} 提供的句柄；客户端断开、超时或回调失败时，
 * 通过该句柄关闭阻塞的上游读取，避免连接和线程继续被占用。</p>
 */
public interface ChatStreamObserver<T> {

    /**
     * 在读取上游响应前交付取消控制句柄，调用方可在任意线程取消并释放阻塞读取。
     *
     */
    void onSubscribe(StreamCancellation cancellation);

    void onAttemptStart(int attempt);

    void onDelta(ChatStreamChunk chunk);

    void onComplete(T response);

    void onError(AiStreamError error);

}
