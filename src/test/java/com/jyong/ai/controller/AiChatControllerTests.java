package com.jyong.ai.controller;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.exception.AiServiceException;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import com.jyong.ai.streaming.web.ChatSseEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AiChatController.class)
class AiChatControllerTests {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AiChatService aiChatService;

    @MockBean
    private AiProperties aiProperties;

    @MockBean(name = "aiStreamingTaskExecutor")
    private TaskExecutor streamingExecutor;

    private final BlockingQueue<Runnable> pendingTasks = new LinkedBlockingQueue<>();

    @BeforeEach
    void configureStreaming() {
        AiProperties.Streaming streaming = new AiProperties.Streaming();
        streaming.setSseTimeoutMs(12345);
        given(aiProperties.getStreaming()).willReturn(streaming);
        willAnswer(invocation -> {
            pendingTasks.add(invocation.getArgument(0));
            return null;
        }).given(streamingExecutor).execute(any(Runnable.class));
    }

    @Test
    void returnsProviderNeutralChatResponse() throws Exception {
        given(aiChatService.chat("问题")).willReturn(new ChatResponse("回答", "mock", "mock-model"));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\" 问题 \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("回答"))
                .andExpect(jsonPath("$.provider").value("mock"))
                .andExpect(jsonPath("$.model").value("mock-model"));
    }

    @Test
    void rejectsMissingMessage() throws Exception {
        assertInvalid("{}", "message 不能为空");
    }

    @Test
    void rejectsBlankMessage() throws Exception {
        assertInvalid("{\"message\":\"   \"}", "message 不能为空");
    }

    @Test
    void rejectsMessageLongerThanLimit() throws Exception {
        String longMessage = new String(new char[4001]).replace('\0', 'a');
        assertInvalid("{\"message\":\"" + longMessage + "\"}", "message 长度不能超过 4000 个字符");
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        assertInvalid("{", "请求体格式错误");
    }

    @Test
    void mapsUpstreamTimeoutWithoutLeakingCause() throws Exception {
        given(aiChatService.chat(anyString())).willThrow(new AiServiceException(
                "UPSTREAM_TIMEOUT", "AI 服务响应超时", HttpStatus.GATEWAY_TIMEOUT,
                new RuntimeException("secret upstream detail")));

        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"问题\"}"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("UPSTREAM_TIMEOUT"))
                .andExpect(jsonPath("$.message").value("AI 服务响应超时"))
                .andExpect(jsonPath("$.cause").doesNotExist())
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    @Test
    void streamsNamedEventsInAttemptDeltaCompleteOrderAndReturnsBeforeBlockingWorkRuns()
            throws Exception {
        StreamCancellation cancellation = new StreamCancellation();
        willAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            ChatStreamObserver<ChatResponse> observer = invocation.getArgument(1);
            observer.onSubscribe(cancellation);
            observer.onAttemptStart(1);
            observer.onDelta(new ChatStreamChunk("答", "mock", "mock-model", 1));
            observer.onComplete(new ChatResponse("答", "mock", "mock-model"));
            return null;
        }).given(aiChatService).chatStream(eq("问题"), any());

        MvcResult result = startStream("{\"message\":\" 问题 \"}");

        assertThat(result.getResponse().getContentAsString()).isEmpty();
        assertThat(result.getRequest().getAsyncContext().getTimeout()).isEqualTo(12345);
        runPendingTask();
        MvcResult completed = mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andReturn();

        String body = responseBody(completed);
        assertEventOrder(body, "event:attempt-start", "event:delta", "event:complete");
        assertThat(body).contains("data:{\"attempt\":1}")
                .contains("\"content\":\"答\"")
                .contains("\"provider\":\"mock\"")
                .contains("\"model\":\"mock-model\"");
        assertThat(cancellation.isCancelled()).isTrue();
    }

    @Test
    void streamUsesTheSameRequestValidationAsTheJsonEndpoint() throws Exception {
        assertStreamInvalid("{}", "message 不能为空");
        assertStreamInvalid("{\"message\":\"   \"}", "message 不能为空");
        String longMessage = new String(new char[4001]).replace('\0', 'a');
        assertStreamInvalid("{\"message\":\"" + longMessage + "\"}",
                "message 长度不能超过 4000 个字符");
        assertStreamInvalid("{", "请求体格式错误");
    }

    @Test
    void sendsOnlySafeServiceErrorDataAndCompletesTheStream() throws Exception {
        StreamCancellation cancellation = new StreamCancellation();
        willAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            ChatStreamObserver<ChatResponse> observer = invocation.getArgument(1);
            observer.onSubscribe(cancellation);
            observer.onError(new AiStreamError("UPSTREAM_ERROR", "AI 服务调用失败"));
            return null;
        }).given(aiChatService).chatStream(anyString(), any());

        MvcResult result = startStream("{\"message\":\"问题\"}");
        runPendingTask();
        String body = responseBody(mockMvc.perform(asyncDispatch(result)).andReturn());

        assertThat(body).contains("event:error")
                .contains("\"code\":\"UPSTREAM_ERROR\"")
                .contains("\"message\":\"AI 服务调用失败\"")
                .doesNotContain("Throwable", "cause", "stackTrace", "secret upstream detail");
        assertThat(cancellation.isCancelled()).isTrue();
    }

    @Test
    void convertsUnexpectedServiceThrowableToSafeErrorEvent() throws Exception {
        willThrow(new IllegalStateException("secret upstream detail"))
                .given(aiChatService).chatStream(anyString(), any());

        MvcResult result = startStream("{\"message\":\"问题\"}");
        runPendingTask();
        String body = responseBody(mockMvc.perform(asyncDispatch(result)).andReturn());

        assertThat(body).contains("event:error", "\"code\":")
                .doesNotContain("secret upstream detail", "IllegalStateException", "Throwable",
                        "cause", "stackTrace");
    }

    @Test
    void rejectsCapacityWithOneSafeErrorEventAndCompletes() throws Exception {
        willThrow(new TaskRejectedException("secret executor state"))
                .given(streamingExecutor).execute(any(Runnable.class));

        MvcResult result = startStream("{\"message\":\"问题\"}");
        String body = responseBody(mockMvc.perform(asyncDispatch(result)).andReturn());

        assertThat(body).contains("event:error")
                .contains("\"code\":\"STREAM_CAPACITY_EXCEEDED\"")
                .doesNotContain("secret executor state", "TaskRejectedException");
        assertThat(count(body, "event:error")).isEqualTo(1);
    }

    @Test
    void timeoutAndServletErrorCallbacksCancelTheSubscribedStream() throws Exception {
        assertLifecycleCallbackCancels(true);
        assertLifecycleCallbackCancels(false);
    }

    @Test
    void sendIOExceptionCancelsAndSuppressesEveryLaterEvent() {
        FailingSseEmitter emitter = new FailingSseEmitter();
        ChatSseEvent observer = new ChatSseEvent(emitter);
        StreamCancellation cancellation = new StreamCancellation();
        observer.onSubscribe(cancellation);

        observer.onDelta(new ChatStreamChunk("first", "mock", "mock-model", 1));
        observer.onError(new AiStreamError("SECOND", "不应发送"));

        assertThat(cancellation.isCancelled()).isTrue();
        assertThat(emitter.sendAttempts).isEqualTo(1);
        assertThat(emitter.completeCalls).isEqualTo(1);
    }

    private void assertInvalid(String body, String message) throws Exception {
        mockMvc.perform(post("/api/ai/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value(message))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    private void assertStreamInvalid(String body, String message) throws Exception {
        mockMvc.perform(post("/api/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value(message));
    }

    private MvcResult startStream(String body) throws Exception {
        return mockMvc.perform(post("/api/ai/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    private void runPendingTask() throws Exception {
        Runnable task = pendingTasks.poll(1, TimeUnit.SECONDS);
        assertThat(task).as("流式任务已提交到受控执行器").isNotNull();
        task.run();
    }

    private void assertLifecycleCallbackCancels(boolean timeout) throws Exception {
        StreamCancellation cancellation = new StreamCancellation();
        willAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            ChatStreamObserver<ChatResponse> observer = invocation.getArgument(1);
            observer.onSubscribe(cancellation);
            return null;
        }).given(aiChatService).chatStream(anyString(), any());

        MvcResult result = startStream("{\"message\":\"问题\"}");
        runPendingTask();
        MockAsyncContext asyncContext = (MockAsyncContext) result.getRequest().getAsyncContext();
        AsyncEvent event = timeout
                ? new AsyncEvent(asyncContext)
                : new AsyncEvent(asyncContext, new IOException("secret client error"));
        for (AsyncListener listener : asyncContext.getListeners()) {
            if (timeout) {
                listener.onTimeout(event);
            } else {
                listener.onError(event);
            }
        }

        assertThat(cancellation.isCancelled()).isTrue();
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("secret client error", "IOException", "Throwable");
        asyncContext.complete();
    }

    private void assertEventOrder(String body, String first, String second, String third) {
        assertThat(body.indexOf(first)).isGreaterThanOrEqualTo(0);
        assertThat(body.indexOf(second)).isGreaterThan(body.indexOf(first));
        assertThat(body.indexOf(third)).isGreaterThan(body.indexOf(second));
    }

    private int count(String value, String needle) {
        int count = 0;
        int index = 0;
        while ((index = value.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }

    private String responseBody(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static final class FailingSseEmitter extends SseEmitter {
        private int sendAttempts;
        private int completeCalls;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            sendAttempts++;
            throw new IOException("client disconnected");
        }

        @Override
        public synchronized void complete() {
            completeCalls++;
            super.complete();
        }
    }
}
