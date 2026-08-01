package com.jyong.ai.streaming.model;

import com.jyong.ai.streaming.ChatStreamObserver;
import com.jyong.ai.streaming.StreamCancellation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class ChatStreamProtocolModelTests {

    @Test
    void carriesDeltaContentAndItsAttemptMetadata() {
        ChatStreamChunk chunk = new ChatStreamChunk("你好", "openai-compatible", "test-model", 2);

        assertThat(chunk.getContent()).isEqualTo("你好");
        assertThat(chunk.getProvider()).isEqualTo("openai-compatible");
        assertThat(chunk.getModel()).isEqualTo("test-model");
        assertThat(chunk.getAttempt()).isEqualTo(2);
    }

    @Test
    void rejectsAnInvalidDeltaAttemptOrMissingMetadata() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> new ChatStreamChunk("内容", "provider", "model", 0));
        assertThatNullPointerException().isThrownBy(
                () -> new ChatStreamChunk(null, "provider", "model", 1));
    }

    @Test
    void carriesOnlySafeErrorCodeAndMessage() {
        AiStreamError error = new AiStreamError("UPSTREAM_UNAVAILABLE", "模型服务暂时不可用");

        assertThat(error.getCode()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(error.getMessage()).isEqualTo("模型服务暂时不可用");
    }

    @Test
    void exposesTheFullObserverLifecycleContract() {
        RecordingObserver observer = new RecordingObserver();
        StreamCancellation cancellation = new StreamCancellation();
        ChatStreamChunk chunk = new ChatStreamChunk("片段", "provider", "model", 1);
        AiStreamError error = new AiStreamError("CANCELLED", "请求已取消");

        observer.onAttemptStart(1);
        observer.onDelta(chunk);
        observer.onComplete("完整响应");
        observer.onError(error);
        observer.onSubscribe(cancellation);

        assertThat(observer.attempt).isEqualTo(1);
        assertThat(observer.chunk).isSameAs(chunk);
        assertThat(observer.response).isEqualTo("完整响应");
        assertThat(observer.error).isSameAs(error);
        assertThat(observer.cancellation).isSameAs(cancellation);
    }

    @Test
    void requiresObserversToReceiveTheCancellationHandle() throws Exception {
        Method onSubscribe = ChatStreamObserver.class.getMethod("onSubscribe", StreamCancellation.class);

        assertThat(onSubscribe.isDefault()).isFalse();
        assertThat(Arrays.stream(ChatStreamObserver.class.getMethods())
                .map(Method::getName)).doesNotContain("isCancelled");
    }

    private static class RecordingObserver implements ChatStreamObserver<String> {
        private int attempt;
        private ChatStreamChunk chunk;
        private String response;
        private AiStreamError error;
        private StreamCancellation cancellation;

        @Override
        public void onAttemptStart(int attempt) {
            this.attempt = attempt;
        }

        @Override
        public void onDelta(ChatStreamChunk chunk) {
            this.chunk = chunk;
        }

        @Override
        public void onComplete(String response) {
            this.response = response;
        }

        @Override
        public void onError(AiStreamError error) {
            this.error = error;
        }

        @Override
        public void onSubscribe(StreamCancellation cancellation) {
            this.cancellation = cancellation;
        }

    }
}
