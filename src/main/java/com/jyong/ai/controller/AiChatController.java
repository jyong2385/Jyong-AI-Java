package com.jyong.ai.controller;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.model.ChatRequest;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.web.ChatSseEvent;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.validation.Valid;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/api/ai")
public class AiChatController {

    private final AiChatService aiChatService;
    private final ThreadPoolTaskExecutor streamingExecutor;
    private final AiProperties properties;

    public AiChatController(AiChatService aiChatService,
                            @Qualifier("aiStreamingTaskExecutor")
                            ThreadPoolTaskExecutor streamingExecutor,
                            AiProperties properties) {
        this.aiChatService = aiChatService;
        this.streamingExecutor = streamingExecutor;
        this.properties = properties;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return aiChatService.chat(request.getMessage().trim());
    }

    /**
     * 立即返回 SSE 通道，并把会阻塞读取上游响应的调用交给独立有界执行器。
     */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@Valid @RequestBody ChatRequest request) {
        SseEmitter emitter = new SseEmitter(properties.getStreaming().getSseTimeoutMs());
        AtomicReference<Future<?>> taskReference = new AtomicReference<>();
        ChatSseEvent observer = new ChatSseEvent(
                emitter, () -> cancelAndRemove(taskReference.get()));
        String message = request.getMessage().trim();
        try {
            Future<?> task = streamingExecutor.submit(() -> {
                if (observer.isTerminated()) {
                    return;
                }
                try {
                    aiChatService.chatStream(message, observer);
                } catch (RuntimeException ignored) {
                    observer.onError(new AiStreamError("STREAM_FAILED", "流式输出失败"));
                }
            });
            taskReference.set(task);
            // completion/timeout/error 可能发生在 submit 返回后、Future 写入前。
            if (observer.isTerminated()) {
                cancelAndRemove(task);
            }
        } catch (RejectedExecutionException ignored) {
            observer.onError(new AiStreamError(
                    "STREAM_CAPACITY_EXCEEDED", "流式服务繁忙，请稍后重试"));
        }
        return emitter;
    }

    private void cancelAndRemove(Future<?> task) {
        if (task == null) {
            return;
        }
        task.cancel(false);
        if (task instanceof Runnable) {
            try {
                streamingExecutor.getThreadPoolExecutor().remove((Runnable) task);
            } catch (IllegalStateException ignored) {
                // 执行器关闭或尚未初始化时，Future 的取消状态仍能阻止任务执行。
            }
        }
    }
}
