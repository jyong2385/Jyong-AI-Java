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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
    private ThreadPoolTaskExecutor streamingExecutor;

    private ThreadPoolExecutor taskQueue;
    private final AtomicReference<Runnable> submittedWork = new AtomicReference<>();

    @BeforeEach
    void configureStreaming() {
        AiProperties.Streaming streaming = new AiProperties.Streaming();
        streaming.setSseTimeoutMs(12345);
        given(aiProperties.getStreaming()).willReturn(streaming);
        taskQueue = new ThreadPoolExecutor(0, 1, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>());
        given(streamingExecutor.getThreadPoolExecutor()).willReturn(taskQueue);
        willAnswer(invocation -> {
            Runnable work = invocation.getArgument(0);
            submittedWork.set(work);
            FutureTask<Void> future = new FutureTask<>(work, null);
            taskQueue.getQueue().add(future);
            return future;
        }).given(streamingExecutor).submit(any(Runnable.class));
    }

    @AfterEach
    void closeTaskQueue() {
        taskQueue.shutdownNow();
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
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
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
                .given(streamingExecutor).submit(any(Runnable.class));

        MvcResult result = startStream("{\"message\":\"问题\"}");
        MvcResult completed = mockMvc.perform(asyncDispatch(result))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();
        String body = responseBody(completed);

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
    void completionWhileTaskIsQueuedCancelsAndRemovesItBeforeServiceInvocation() throws Exception {
        MvcResult result = startStream("{\"message\":\"问题\"}");
        Future<?> queued = queuedFuture();

        ((MockAsyncContext) result.getRequest().getAsyncContext()).complete();
        ((Runnable) queued).run();
        submittedWork.get().run();

        assertThat(queued.isCancelled()).isTrue();
        assertThat(taskQueue.getQueue()).isEmpty();
        verify(aiChatService, never()).chatStream(anyString(), any());
    }

    @Test
    void timeoutWhileTaskIsQueuedCancelsAndRemovesItBeforeServiceInvocation() throws Exception {
        MvcResult result = startStream("{\"message\":\"问题\"}");
        Future<?> queued = queuedFuture();

        fireTimeout((MockAsyncContext) result.getRequest().getAsyncContext());
        ((Runnable) queued).run();
        submittedWork.get().run();

        assertThat(queued.isCancelled()).isTrue();
        assertThat(taskQueue.getQueue()).isEmpty();
        verify(aiChatService, never()).chatStream(anyString(), any());
    }

    @Test
    void terminalBeforeFutureAssignmentIsCancelledAndRemovedAfterSubmitReturns() throws Exception {
        AtomicReference<FutureTask<Void>> returnedFuture = new AtomicReference<>();
        willAnswer(invocation -> {
            Runnable work = invocation.getArgument(0);
            FutureTask<Void> future = new FutureTask<>(work, null);
            returnedFuture.set(future);
            taskQueue.getQueue().add(future);
            work.run();
            return future;
        }).given(streamingExecutor).submit(any(Runnable.class));
        willAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            ChatStreamObserver<ChatResponse> observer = invocation.getArgument(1);
            observer.onSubscribe(new StreamCancellation());
            observer.onComplete(new ChatResponse("完成", "mock", "mock-model"));
            return null;
        }).given(aiChatService).chatStream(anyString(), any());

        MvcResult result = startStream("{\"message\":\"问题\"}");

        assertThat(returnedFuture.get()).isCancelled();
        assertThat(taskQueue.getQueue()).isEmpty();
        mockMvc.perform(asyncDispatch(result))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    @Test
    void independentEmitterCompletionCancelsAnAlreadySubscribedStream() {
        CallbackSseEmitter emitter = new CallbackSseEmitter();
        ChatSseEvent observer = new ChatSseEvent(emitter);
        StreamCancellation cancellation = new StreamCancellation();
        observer.onSubscribe(cancellation);

        emitter.fireCompletion();

        assertThat(observer.isTerminated()).isTrue();
        assertThat(cancellation.isCancelled()).isTrue();
    }

    @Test
    void lifecycleAndServiceTerminalRacesEmitAtMostOneTerminalAndNoLaterDelta()
            throws Exception {
        for (Lifecycle lifecycle : Lifecycle.values()) {
            for (boolean serviceCompletes : new boolean[]{true, false}) {
                RecordingSseEmitter emitter = new RecordingSseEmitter();
                ChatSseEvent observer = new ChatSseEvent(emitter);
                StreamCancellation cancellation = new StreamCancellation();
                observer.onSubscribe(cancellation);

                race(() -> emitter.fire(lifecycle), () -> {
                    if (serviceCompletes) {
                        observer.onComplete(new ChatResponse("完成", "mock", "mock-model"));
                    } else {
                        observer.onError(new AiStreamError("SAFE_ERROR", "安全错误"));
                    }
                });
                int terminalSends = emitter.sendAttempts.get();
                observer.onDelta(new ChatStreamChunk("late", "mock", "mock-model", 1));

                assertThat(terminalSends).isBetween(0, 1);
                assertThat(emitter.sendAttempts.get()).isEqualTo(terminalSends);
                assertThat(emitter.completeCalls.get()).isBetween(0, 1);
                assertThat(observer.isTerminated()).isTrue();
                assertThat(cancellation.isCancelled()).isTrue();
            }
        }
    }

    @Test
    void adapterCatchesEmitterSendIOExceptionThenCompletesCancelsAndSuppressesLaterEvents() {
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
        Runnable task = taskQueue.getQueue().poll(1, TimeUnit.SECONDS);
        assertThat(task).as("流式任务已提交到受控执行器").isNotNull();
        task.run();
    }

    private Future<?> queuedFuture() throws Exception {
        Runnable task = taskQueue.getQueue().poll(1, TimeUnit.SECONDS);
        assertThat(task).as("流式任务已进入实际线程池队列").isNotNull();
        taskQueue.getQueue().add(task);
        return (Future<?>) task;
    }

    private void fireTimeout(MockAsyncContext asyncContext) throws Exception {
        AsyncEvent event = new AsyncEvent(asyncContext);
        for (AsyncListener listener : asyncContext.getListeners()) {
            listener.onTimeout(event);
        }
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

    private void race(Runnable first, Runnable second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Future<?> firstCall = executor.submit(() -> runAfterBarrier(barrier, first));
            Future<?> secondCall = executor.submit(() -> runAfterBarrier(barrier, second));
            firstCall.get(1, TimeUnit.SECONDS);
            secondCall.get(1, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    private void runAfterBarrier(CyclicBarrier barrier, Runnable action) {
        try {
            barrier.await(1, TimeUnit.SECONDS);
            action.run();
        } catch (Exception exception) {
            throw new AssertionError("并发测试同步失败", exception);
        }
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

    private enum Lifecycle {
        COMPLETION, TIMEOUT, ERROR
    }

    private static class CallbackSseEmitter extends SseEmitter {
        private Runnable completionCallback;
        private Runnable timeoutCallback;
        private Consumer<Throwable> errorCallback;

        @Override
        public synchronized void onCompletion(Runnable callback) {
            super.onCompletion(callback);
            completionCallback = callback;
        }

        @Override
        public synchronized void onTimeout(Runnable callback) {
            super.onTimeout(callback);
            timeoutCallback = callback;
        }

        @Override
        public synchronized void onError(Consumer<Throwable> callback) {
            super.onError(callback);
            errorCallback = callback;
        }

        void fireCompletion() {
            completionCallback.run();
        }

        void fire(Lifecycle lifecycle) {
            if (lifecycle == Lifecycle.COMPLETION) {
                completionCallback.run();
            } else if (lifecycle == Lifecycle.TIMEOUT) {
                timeoutCallback.run();
            } else {
                errorCallback.accept(new IOException("secret lifecycle detail"));
            }
        }
    }

    private static final class RecordingSseEmitter extends CallbackSseEmitter {
        private final AtomicInteger sendAttempts = new AtomicInteger();
        private final AtomicInteger completeCalls = new AtomicInteger();

        @Override
        public void send(SseEventBuilder builder) {
            sendAttempts.incrementAndGet();
        }

        @Override
        public synchronized void complete() {
            completeCalls.incrementAndGet();
            super.complete();
        }
    }
}
