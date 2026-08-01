package com.jyong.ai.streaming.web;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Objects;

/**
 * 将文本流观察者事件适配为具名 SSE，并在任一终止路径上取消阻塞的上游读取。
 *
 * <p>所有发送和状态切换都在同一监视器内串行化，避免 Servlet 生命周期回调与工作线程
 * 并发产生终态后的事件。发送失败代表客户端已不可用，此时只取消并完成，不再补发错误事件。</p>
 */
public final class ChatSseEvent implements ChatStreamObserver<ChatResponse> {

    private final SseEmitter emitter;
    private final Runnable terminationCallback;
    private StreamCancellation cancellation;
    private boolean terminated;

    public ChatSseEvent(SseEmitter emitter) {
        this(emitter, () -> { });
    }

    /**
     * @param terminationCallback 首次终止时调用，用于取消并移除尚未执行的 Web 工作任务
     */
    public ChatSseEvent(SseEmitter emitter, Runnable terminationCallback) {
        this.emitter = Objects.requireNonNull(emitter, "emitter 不能为空");
        this.terminationCallback = Objects.requireNonNull(
                terminationCallback, "terminationCallback 不能为空");
        emitter.onCompletion(this::cancelFromLifecycle);
        emitter.onTimeout(this::cancelFromLifecycle);
        emitter.onError(ignored -> cancelFromLifecycle());
    }

    /** 供任务启动边界检查，避免已终止的排队任务进入阻塞服务调用。 */
    public synchronized boolean isTerminated() {
        return terminated;
    }

    @Override
    public synchronized void onSubscribe(StreamCancellation cancellation) {
        Objects.requireNonNull(cancellation, "cancellation 不能为空");
        if (this.cancellation != null && this.cancellation != cancellation) {
            cancellation.cancel();
            return;
        }
        this.cancellation = cancellation;
        if (terminated) {
            cancellation.cancel();
        }
    }

    @Override
    public synchronized void onAttemptStart(int attempt) {
        if (!terminated) {
            sendNonTerminal("attempt-start", new AttemptStart(attempt));
        }
    }

    @Override
    public synchronized void onDelta(ChatStreamChunk chunk) {
        if (!terminated) {
            sendNonTerminal("delta", chunk);
        }
    }

    @Override
    public synchronized void onComplete(ChatResponse response) {
        sendTerminal("complete", response);
    }

    @Override
    public synchronized void onError(AiStreamError error) {
        sendTerminal("error", error);
    }

    private void sendNonTerminal(String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (IOException | RuntimeException ignored) {
            terminateWithoutAnotherEvent();
        }
    }

    private void sendTerminal(String name, Object data) {
        if (terminated) {
            return;
        }
        terminated = true;
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (IOException | RuntimeException ignored) {
            // 终态发送失败时客户端已不可用，不能再尝试发送第二个 error 事件。
        } finally {
            terminateResources();
            completeQuietly();
        }
    }

    private synchronized void cancelFromLifecycle() {
        if (terminated) {
            return;
        }
        terminated = true;
        terminateResources();
    }

    private void terminateWithoutAnotherEvent() {
        terminated = true;
        terminateResources();
        completeQuietly();
    }

    private void terminateResources() {
        cancelCurrent();
        try {
            terminationCallback.run();
        } catch (RuntimeException ignored) {
            // 终止通知不能破坏 SSE 单终态和上游取消边界。
        }
    }

    private void cancelCurrent() {
        if (cancellation != null) {
            cancellation.cancel();
        }
    }

    private void completeQuietly() {
        try {
            emitter.complete();
        } catch (RuntimeException ignored) {
            // 客户端生命周期可能已先结束；上游取消已经完成。
        }
    }

    /** attempt-start 的 JSON 数据模型。 */
    public static final class AttemptStart {
        private final int attempt;

        public AttemptStart(int attempt) {
            if (attempt < 1) {
                throw new IllegalArgumentException("attempt 必须大于等于 1");
            }
            this.attempt = attempt;
        }

        public int getAttempt() {
            return attempt;
        }
    }
}
