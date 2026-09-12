package com.jyong.ai.embedding;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryEmbeddingRateLimiterTests {

    @Test
    void limitsInFlightRequestsAndTimesOutWaitingCall() throws Exception {
        InMemoryEmbeddingRateLimiter limiter = new InMemoryEmbeddingRateLimiter(100, 1,
                Duration.ofMillis(80));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<String> first = executor.submit(() -> limiter.execute(() -> {
                entered.countDown();
                release.await();
                return "first";
            }));
            assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> limiter.execute(() -> "second"))
                    .isInstanceOf(EmbeddingRateLimitException.class)
                    .hasMessageContaining("并发许可");
            release.countDown();
            assertThat(first.get(1, TimeUnit.SECONDS)).isEqualTo("first");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void releasesPermitWhenActionFails() throws Exception {
        InMemoryEmbeddingRateLimiter limiter = new InMemoryEmbeddingRateLimiter(100, 1,
                Duration.ofMillis(100));

        assertThatThrownBy(() -> limiter.execute(() -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(limiter.execute(() -> "available")).isEqualTo("available");
    }

    @Test
    void spacesRequestStartsAccordingToConfiguredRate() throws Exception {
        InMemoryEmbeddingRateLimiter limiter = new InMemoryEmbeddingRateLimiter(10, 1,
                Duration.ofSeconds(1));

        limiter.execute(() -> "first");
        long started = System.nanoTime();
        limiter.execute(() -> "second");

        assertThat(System.nanoTime() - started)
                .isGreaterThanOrEqualTo(Duration.ofMillis(80).toNanos());
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> new InMemoryEmbeddingRateLimiter(0, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InMemoryEmbeddingRateLimiter(1, 0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InMemoryEmbeddingRateLimiter(1, 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InMemoryEmbeddingRateLimiter(1, 1, -1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitsTokensPerMinuteAndRejectsSingleRequestOverCapacity() throws Exception {
        InMemoryEmbeddingRateLimiter limiter = new InMemoryEmbeddingRateLimiter(100, 1,
                60, Duration.ofMillis(80));

        assertThat(limiter.execute(60, () -> "first")).isEqualTo("first");
        assertThatThrownBy(() -> limiter.execute(1, () -> "second"))
                .isInstanceOf(EmbeddingRateLimitException.class)
                .hasMessageContaining("token");
        assertThatThrownBy(() -> limiter.execute(61, () -> "too-large"))
                .isInstanceOf(EmbeddingRateLimitException.class)
                .hasMessageContaining("超过");
    }

    @Test
    void propagatesInterruptedExceptionAndRestoresInterruptFlag() throws Exception {
        InMemoryEmbeddingRateLimiter limiter = new InMemoryEmbeddingRateLimiter(100, 1,
                Duration.ofSeconds(1));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch waitingStarted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = executor.submit(() -> limiter.execute(() -> {
                entered.countDown();
                release.await();
                return "first";
            }));
            assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
            Thread waiting = new Thread(() -> {
                try {
                    waitingStarted.countDown();
                    limiter.execute(() -> "second");
                } catch (InterruptedException expected) {
                    assertThat(Thread.currentThread().isInterrupted()).isTrue();
                    interrupted.countDown();
                } catch (Exception unexpected) {
                    throw new AssertionError(unexpected);
                }
            });
            waiting.start();
            assertThat(waitingStarted.await(1, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(50);
            waiting.interrupt();
            waiting.join(1000);
            assertThat(interrupted.await(1, TimeUnit.SECONDS)).isTrue();
            release.countDown();
            first.get(1, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
