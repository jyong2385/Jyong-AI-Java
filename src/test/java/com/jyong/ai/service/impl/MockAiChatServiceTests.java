package com.jyong.ai.service.impl;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import com.jyong.ai.streaming.model.AiStreamError;
import com.jyong.ai.streaming.model.ChatStreamChunk;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MockAiChatServiceTests {

    @Test
    void returnsDeterministicLocalResponse() {
        MockAiChatService service = new MockAiChatService();

        ChatResponse response = service.chat("什么是大语言模型？");

        assertThat(response.getContent()).isEqualTo("Mock AI 收到消息：什么是大语言模型？");
        assertThat(response.getProvider()).isEqualTo("mock");
        assertThat(response.getModel()).isEqualTo("mock-model");
    }

    @Test
    void streamsOneTextDeltaWhoseContentEqualsTheFinalResponse() {
        MockAiChatService service = new MockAiChatService();
        RecordingObserver<ChatResponse> observer = new RecordingObserver<>();

        service.chatStream("什么是大语言模型？", observer);

        assertThat(observer.cancellation).isNotNull();
        assertThat(observer.attempts).containsExactly(1);
        assertThat(observer.deltas).extracting(ChatStreamChunk::getContent)
                .containsExactly("Mock AI 收到消息：什么是大语言模型？");
        assertThat(observer.deltas).extracting(ChatStreamChunk::getAttempt).containsExactly(1);
        assertThat(observer.result.getContent())
                .isEqualTo(observer.deltas.get(0).getContent());
        assertThat(observer.result.getProvider()).isEqualTo("mock");
        assertThat(observer.result.getModel()).isEqualTo("mock-model");
        assertThat(observer.errors).isEmpty();
    }

    @Test
    void structuredStreamPreservesEmptyJavaBeanMockSemantics() {
        MockAiChatService service = new MockAiChatService();
        RecordingObserver<StructuredChatResponse<EmptyResult>> observer = new RecordingObserver<>();

        service.chatStream("生成结果", EmptyResult.class, observer);

        assertThat(observer.cancellation).isNotNull();
        assertThat(observer.attempts).containsExactly(1);
        assertThat(observer.result.getData()).isNotNull();
        assertThat(observer.result.getData().getText()).isNull();
        assertThat(observer.result.getProvider()).isEqualTo("mock");
        assertThat(observer.result.getModel()).isEqualTo("mock-model");
        assertThat(observer.result.getAttempts()).isEqualTo(1);
        assertThat(observer.errors).isEmpty();
    }

    public static class EmptyResult {
        private String text;

        public EmptyResult() {
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }

    private static final class RecordingObserver<T> implements ChatStreamObserver<T> {
        private final List<Integer> attempts = new ArrayList<>();
        private final List<ChatStreamChunk> deltas = new ArrayList<>();
        private final List<AiStreamError> errors = new ArrayList<>();
        private StreamCancellation cancellation;
        private T result;

        @Override
        public void onSubscribe(StreamCancellation cancellation) {
            this.cancellation = cancellation;
        }

        @Override
        public void onAttemptStart(int attempt) {
            attempts.add(attempt);
        }

        @Override
        public void onDelta(ChatStreamChunk chunk) {
            deltas.add(chunk);
        }

        @Override
        public void onComplete(T response) {
            result = response;
        }

        @Override
        public void onError(AiStreamError error) {
            errors.add(error);
        }
    }
}
