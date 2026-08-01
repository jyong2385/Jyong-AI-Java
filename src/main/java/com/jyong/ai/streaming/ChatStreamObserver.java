package com.jyong.ai.streaming;

import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;

/**
 * 接收聊天流生命周期事件的调用方协议。
 *
 * <p>实现方应快速返回；若 {@link #isCancelled()} 返回 {@code true}，流服务会停止读取上游响应，
 * 以避免客户端断开后继续占用连接和线程。</p>
 */
public interface ChatStreamObserver<T> {

    /**
     * 在读取上游响应前交付取消控制句柄，调用方可在任意线程取消并释放阻塞读取。
     *
     * <p>默认空实现使既有观察者无需为不关心取消控制的场景增加样板代码。</p>
     */
    default void onSubscribe(StreamCancellation cancellation) {
        // 默认观察者只接收业务事件。
    }

    void onAttemptStart(int attempt);

    void onDelta(ChatStreamChunk chunk);

    void onComplete(T response);

    void onError(AiStreamError error);

    boolean isCancelled();
}
