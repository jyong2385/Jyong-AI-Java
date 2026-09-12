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
    private final long configuredMaxTokensPerBatch;
    private final EmbeddingTokenEstimator tokenEstimator;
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
        this(delegate, limiter, batchSize, 0L, null, maxAttempts,
                initialBackoff, maxBackoff, jitterRatio);
    }

    /**
     * 创建同时受切片数量和 token 上限约束的客户端。
     *
     * @param maxTokensPerBatch 单批最大 token，必须大于 0
     * @param tokenEstimator 与实际模型匹配的 token 估算器
     */
    public RateLimitedEmbeddingClient(EmbeddingClient<T> delegate, EmbeddingRateLimiter limiter,
                                      int batchSize, long maxTokensPerBatch,
                                      EmbeddingTokenEstimator tokenEstimator, int maxAttempts,
                                      Duration initialBackoff, Duration maxBackoff,
                                      double jitterRatio) {
        this.delegate = Objects.requireNonNull(delegate, "delegate 不能为空");
        this.limiter = Objects.requireNonNull(limiter, "limiter 不能为空");
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize 必须大于 0");
        }
        if (maxTokensPerBatch < 0) {
            throw new IllegalArgumentException("maxTokensPerBatch 不能小于 0");
        }
        if (maxTokensPerBatch > 0 && tokenEstimator == null) {
            throw new IllegalArgumentException("启用 token 上限时必须提供 tokenEstimator");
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
        this.configuredMaxTokensPerBatch = maxTokensPerBatch;
        this.tokenEstimator = tokenEstimator;
        this.maxAttempts = maxAttempts;
        this.initialBackoffNanos = initialBackoff.toNanos();
        this.maxBackoffNanos = maxBackoff.toNanos();
        this.jitterRatio = jitterRatio;
    }

    /** 按顺序处理批次，返回值顺序与批次顺序一致。 */
    public List<T> embedInBatches(List<String> chunks) throws Exception {
        if (configuredMaxTokensPerBatch > 0) {
            return embedInTokenAwareBatches(chunks);
        }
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
        if (configuredMaxTokensPerBatch > 0) {
            return embedInTokenAwareBatches(chunks, batchSize);
        }
        if (chunks.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> results = new ArrayList<>((chunks.size() + batchSize - 1) / batchSize);
        for (int start = 0; start < chunks.size(); start += batchSize) {
            int end = Math.min(start + batchSize, chunks.size());
            results.add(invokeWithRetry(new ArrayList<>(chunks.subList(start, end)), 0L));
        }
        return results;
    }

    /** 按 token 和切片数量动态组批，避免长切片把单次请求推过模型上限。 */
    public List<T> embedInTokenAwareBatches(List<String> chunks) throws Exception {
        return embedInTokenAwareBatches(chunks, configuredBatchSize);
    }

    private List<T> embedInTokenAwareBatches(List<String> chunks, int batchSize) throws Exception {
        if (tokenEstimator == null || configuredMaxTokensPerBatch <= 0) {
            throw new IllegalStateException("未配置 tokenEstimator 或 maxTokensPerBatch");
        }
        if (chunks == null) {
            throw new IllegalArgumentException("chunks 不能为空");
        }
        if (chunks.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> results = new ArrayList<>();
        List<String> batch = new ArrayList<>();
        long batchTokens = 0L;
        for (String chunk : chunks) {
            long chunkTokens = tokenEstimator.estimate(chunk);
            if (chunkTokens <= 0) {
                throw new IllegalArgumentException("tokenEstimator 必须返回正数");
            }
            if (chunkTokens > configuredMaxTokensPerBatch) {
                throw new IllegalArgumentException("单个切片超过 maxTokensPerBatch");
            }
            boolean full = batch.size() >= batchSize
                    || (!batch.isEmpty() && batchTokens > configuredMaxTokensPerBatch - chunkTokens);
            if (full) {
                results.add(invokeWithRetry(batch, batchTokens));
                batch = new ArrayList<>();
                batchTokens = 0L;
            }
            batch.add(chunk);
            batchTokens += chunkTokens;
        }
        if (!batch.isEmpty()) {
            results.add(invokeWithRetry(batch, batchTokens));
        }
        return results;
    }

    private T invokeWithRetry(List<String> batch, long estimatedTokens) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return limiter.execute(estimatedTokens, () -> delegate.embed(batch));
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
