package com.jyong.ai.controller;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.model.ChatRequest;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.web.ChatSseEvent;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.validation.Valid;
import java.util.concurrent.RejectedExecutionException;

@RestController
@RequestMapping("/api/ai")
public class AiChatController {

    private final AiChatService aiChatService;
    private final TaskExecutor streamingExecutor;
    private final AiProperties properties;

    public AiChatController(AiChatService aiChatService,
                            @Qualifier("aiStreamingTaskExecutor") TaskExecutor streamingExecutor,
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
        ChatSseEvent observer = new ChatSseEvent(emitter);
        String message = request.getMessage().trim();
        try {
            streamingExecutor.execute(() -> {
                try {
                    aiChatService.chatStream(message, observer);
                } catch (RuntimeException ignored) {
                    observer.onError(new AiStreamError("STREAM_FAILED", "流式输出失败"));
                }
            });
        } catch (RejectedExecutionException ignored) {
            observer.onError(new AiStreamError(
                    "STREAM_CAPACITY_EXCEEDED", "流式服务繁忙，请稍后重试"));
        }
        return emitter;
    }
}
