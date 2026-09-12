package com.jyong.ai.embedding;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.springframework.web.client.HttpStatusCodeException;

/** 将切片批处理、统一限流和有限重试组合成一个可复用的向量化调用入口。 */
public class RateLimitedEmbeddingClient<T> {
    private final EmbeddingClient<T> delegate;
    private final EmbeddingRateLimiter limiter;
    private final int configuredBatchSize;
    private final int maxAttempts;
    private final long initialBackoffNanos;
    private final long maxBackoffNanos;
    private final double jitterRatio;

    public RateLimitedEmbeddingClient(EmbeddingClient<T> delegate, EmbeddingRateLimiter limiter,
                                      int maxAttempts, Duration initialBackoff,
                                      Duration maxBackoff, double jitterRatio) {
        this(delegate, limiter, 10, maxAttempts, initialBackoff, maxBackoff, jitterRatio);
    }

    public RateLimitedEmbeddingClient(EmbeddingClient<T> delegate, EmbeddingRateLimiter limiter,
                                      int batchSize, int maxAttempts, Duration initialBackoff,
                                      Duration maxBackoff, double jitterRatio) {
        this.delegate = Objects.requireNonNull(delegate, "delegate 不能为空");
        this.limiter = Objects.requireNonNull(limiter, "limiter 不能为空");
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize 必须大于 0");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts 必须大于 0");
        }
        if (initialBackoff == null || initialBackoff.isNegative()
                || maxBackoff == null || maxBackoff.isNegative()
                || maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("退避时间配置无效");
        }
        if (jitterRatio < 0D || jitterRatio > 1D || Double.isNaN(jitterRatio)) {
            throw new IllegalArgumentException("jitterRatio 必须在 0 到 1 之间");
        }
        this.configuredBatchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.initialBackoffNanos = initialBackoff.toNanos();
        this.maxBackoffNanos = maxBackoff.toNanos();
        this.jitterRatio = jitterRatio;
    }

    /** 按顺序处理批次，返回值顺序与批次顺序一致。 */
    public List<T> embedInBatches(List<String> chunks) throws Exception {
        return embedInBatches(chunks, configuredBatchSize);
    }

    /** 按调用方指定的批大小处理，适合临时覆盖配置的场景。 */
    public List<T> embedInBatches(List<String> chunks, int batchSize) throws Exception {
        if (chunks == null) {
            throw new IllegalArgumentException("chunks 不能为空");
        }
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize 必须大于 0");
        }
        if (chunks.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> results = new ArrayList<>((chunks.size() + batchSize - 1) / batchSize);
        for (int start = 0; start < chunks.size(); start += batchSize) {
            int end = Math.min(start + batchSize, chunks.size());
            results.add(invokeWithRetry(new ArrayList<>(chunks.subList(start, end))));
        }
        return results;
    }

    private T invokeWithRetry(List<String> batch) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return limiter.execute(() -> delegate.embed(batch));
            } catch (Exception failure) {
                // 429/503 属于模型暂时不可用；本地限流等待超时同样允许稍后重试。
                if (!isRetryable(failure)) {
                    throw failure;
                }
                if (attempt >= maxAttempts) {
                    throw failure;
                }
                sleep(backoffNanos(attempt));
            }
        }
    }

    private boolean isRetryable(Exception failure) {
        if (failure instanceof EmbeddingTransientException
                || failure instanceof EmbeddingRateLimitException) {
            return true;
        }
        if (failure instanceof HttpStatusCodeException) {
            int status = ((HttpStatusCodeException) failure).getRawStatusCode();
            return status == 429 || status == 503;
        }
        return false;
    }

    private long backoffNanos(int attempt) {
        long base = initialBackoffNanos;
        for (int i = 1; i < attempt && base < maxBackoffNanos; i++) {
            if (base > maxBackoffNanos / 2) {
                base = maxBackoffNanos;
            } else {
                base *= 2;
            }
        }
        if (base == 0 || jitterRatio == 0D) {
            return base;
        }
        double factor = 1D + ThreadLocalRandom.current().nextDouble(-jitterRatio, jitterRatio);
        return Math.max(0L, Math.min(maxBackoffNanos, (long) (base * factor)));
    }

    private void sleep(long nanos) throws InterruptedException {
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        }
    }
}
