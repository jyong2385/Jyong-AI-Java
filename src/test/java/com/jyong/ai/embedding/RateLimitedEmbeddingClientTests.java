package com.jyong.ai.embedding;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimitedEmbeddingClientTests {

    @Test
    void splitsChunksInOrderAndUsesConfiguredBatchSize() throws Exception {
        List<List<String>> received = new ArrayList<>();
        RateLimitedEmbeddingClient<String> client = new RateLimitedEmbeddingClient<>(batch -> {
            received.add(new ArrayList<>(batch));
            return String.join(",", batch);
        }, new InMemoryEmbeddingRateLimiter(1000, 1, Duration.ofSeconds(1)),
                2, 1, Duration.ZERO, Duration.ZERO, 0D);

        List<String> result = client.embedInBatches(Arrays.asList("a", "b", "c", "d", "e"));

        assertThat(received).containsExactly(
                Arrays.asList("a", "b"), Arrays.asList("c", "d"),
                Collections.singletonList("e"));
        assertThat(result).containsExactly("a,b", "c,d", "e");
    }

    @Test
    void retriesOnlyTransientFailuresUpToMaximumAttempts() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RateLimitedEmbeddingClient<String> client = client(batch -> {
            if (calls.incrementAndGet() < 3) {
                throw new EmbeddingTransientException("模型暂时不可用");
            }
            return "ok";
        }, 3);

        assertThat(client.embedInBatches(Collections.singletonList("chunk"), 10))
                .containsExactly("ok");
        assertThat(calls).hasValue(3);
    }

    @Test
    void doesNotRetryNonTransientFailure() {
        AtomicInteger calls = new AtomicInteger();
        RateLimitedEmbeddingClient<String> client = client(batch -> {
            calls.incrementAndGet();
            throw new IllegalArgumentException("参数错误");
        }, 3);

        assertThatThrownBy(() -> client.embedInBatches(Collections.singletonList("chunk"), 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void retriesServiceUnavailableResponse() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RateLimitedEmbeddingClient<String> client = client(batch -> {
            if (calls.incrementAndGet() == 1) {
                throw HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE,
                        "服务暂时不可用", HttpHeaders.EMPTY, new byte[0], null);
            }
            return "ok";
        }, 2);

        assertThat(client.embedInBatches(Collections.singletonList("chunk"), 10))
                .containsExactly("ok");
        assertThat(calls).hasValue(2);
    }

    @Test
    void retriesWhenLocalRateLimitWaitTimesOut() throws Exception {
        AtomicInteger limiterCalls = new AtomicInteger();
        EmbeddingRateLimiter limiter = new EmbeddingRateLimiter() {
            @Override
            public <T> T execute(java.util.concurrent.Callable<T> action) throws Exception {
                if (limiterCalls.incrementAndGet() == 1) {
                    throw new EmbeddingRateLimitException("等待超时");
                }
                return action.call();
            }
        };
        RateLimitedEmbeddingClient<String> client = new RateLimitedEmbeddingClient<>(
                batch -> "ok", limiter, 1, 2, Duration.ZERO, Duration.ZERO, 0D);

        assertThat(client.embedInBatches(Collections.singletonList("chunk"), 10))
                .containsExactly("ok");
        assertThat(limiterCalls).hasValue(2);
    }

    @Test
    void splitsByChunkCountAndEstimatedTokens() throws Exception {
        List<List<String>> received = new ArrayList<>();
        RateLimitedEmbeddingClient<String> client = new RateLimitedEmbeddingClient<>(
                batch -> {
                    received.add(new ArrayList<>(batch));
                    return String.join(",", batch);
                }, new InMemoryEmbeddingRateLimiter(1000, 1, 1000, Duration.ofSeconds(1)),
                3, 5, text -> text.length(), 1, Duration.ZERO, Duration.ZERO, 0D);

        assertThat(client.embedInBatches(Arrays.asList("aa", "bbb", "c", "dddd")))
                .containsExactly("aa,bbb", "c,dddd");
        assertThat(received).containsExactly(
                Arrays.asList("aa", "bbb"), Arrays.asList("c", "dddd"));
    }

    @Test
    void rejectsChunkLargerThanTokenBatchLimit() {
        RateLimitedEmbeddingClient<String> client = new RateLimitedEmbeddingClient<>(
                batch -> "ok", new InMemoryEmbeddingRateLimiter(1000, 1, 1000, Duration.ofSeconds(1)),
                10, 3, text -> text.length(), 1, Duration.ZERO, Duration.ZERO, 0D);

        assertThatThrownBy(() -> client.embedInBatches(Collections.singletonList("long")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("超过");
    }

    @Test
    void rejectsInvalidBatchSizeAndNullInput() throws Exception {
        RateLimitedEmbeddingClient<String> client = client(batch -> "ok", 1);

        assertThatThrownBy(() -> client.embedInBatches(null, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.embedInBatches(Collections.singletonList("a"), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(client.embedInBatches(Collections.<String>emptyList(), 10)).isEmpty();
    }

    private RateLimitedEmbeddingClient<String> client(EmbeddingClient<String> delegate,
                                                       int maxAttempts) {
        return new RateLimitedEmbeddingClient<>(delegate,
                new InMemoryEmbeddingRateLimiter(1000, 1, Duration.ofSeconds(1)),
                maxAttempts, Duration.ZERO, Duration.ZERO, 0D);
    }
}
