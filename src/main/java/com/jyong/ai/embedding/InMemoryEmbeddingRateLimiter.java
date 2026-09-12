package com.jyong.ai.embedding;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * JVM 内存限流器。
 *
 * <p>Semaphore 防止多个文档同时把请求堆到模型侧；单调时钟维护全局请求启动间隔，
 * 因此所有文档必须共享同一个实例才能形成全局上限。</p>
 */
public class InMemoryEmbeddingRateLimiter implements EmbeddingRateLimiter {
    private final Semaphore concurrency;
    private final long intervalNanos;
    private final long maxWaitNanos;
    private final long tokensPerMinute;
    private final Object tokenLock = new Object();
    private double availableTokens;
    private long lastTokenRefillNanos;
    private final Object rateLock = new Object();
    private long nextRequestNanos;

    public InMemoryEmbeddingRateLimiter(double requestsPerSecond, int maxConcurrentRequests,
                                        Duration maxWait) {
        this(requestsPerSecond, maxConcurrentRequests, 0L, maxWait);
    }

    public InMemoryEmbeddingRateLimiter(double requestsPerSecond, int maxConcurrentRequests,
                                        long tokensPerMinute, Duration maxWait) {
        if (Double.isNaN(requestsPerSecond) || Double.isInfinite(requestsPerSecond)
                || requestsPerSecond <= 0) {
            throw new IllegalArgumentException("requestsPerSecond 必须大于 0");
        }
        if (maxConcurrentRequests <= 0) {
            throw new IllegalArgumentException("maxConcurrentRequests 必须大于 0");
        }
        if (tokensPerMinute < 0) {
            throw new IllegalArgumentException("tokensPerMinute 不能小于 0");
        }
        if (maxWait == null || maxWait.isZero() || maxWait.isNegative()) {
            throw new IllegalArgumentException("maxWait 必须大于 0");
        }
        long interval = (long) (1_000_000_000D / requestsPerSecond);
        if (interval <= 0) {
            throw new IllegalArgumentException("requestsPerSecond 过大，无法使用纳秒精度");
        }
        this.concurrency = new Semaphore(maxConcurrentRequests, true);
        this.intervalNanos = interval;
        this.maxWaitNanos = maxWait.toNanos();
        this.tokensPerMinute = tokensPerMinute;
        this.availableTokens = tokensPerMinute;
        this.lastTokenRefillNanos = System.nanoTime();
    }

    @Override
    public <T> T execute(Callable<T> action) throws Exception {
        return execute(0L, action);
    }

    @Override
    public <T> T execute(long estimatedTokens, Callable<T> action) throws Exception {
        if (action == null) {
            throw new IllegalArgumentException("action 不能为空");
        }
        if (estimatedTokens < 0) {
            throw new IllegalArgumentException("estimatedTokens 不能小于 0");
        }
        if (tokensPerMinute > 0 && estimatedTokens > tokensPerMinute) {
            throw new EmbeddingRateLimitException("单次请求 token 数超过每分钟 token 配额");
        }
        boolean acquired = false;
        long deadline = deadline();
        try {
            acquirePermit(deadline);
            acquired = true;
            reserveRateSlot(deadline);
            reserveTokens(estimatedTokens, deadline);
            return action.call();
        } catch (InterruptedException interrupted) {
            // 限流等待被取消时恢复中断标记，交由上层任务停止当前文档。
            Thread.currentThread().interrupt();
            throw interrupted;
        } finally {
            // 无论模型调用成功、失败还是被中断，都必须归还并发许可。
            if (acquired) {
                concurrency.release();
            }
        }
    }

    private void reserveTokens(long requested, long deadline)
            throws InterruptedException, EmbeddingRateLimitException {
        if (tokensPerMinute == 0 || requested == 0) {
            return;
        }
        while (true) {
            long waitNanos;
            synchronized (tokenLock) {
                long now = System.nanoTime();
                refillTokens(now);
                if (availableTokens >= requested) {
                    availableTokens -= requested;
                    return;
                }
                double missing = requested - availableTokens;
                double tokensPerNano = tokensPerMinute / 60_000_000_000D;
                waitNanos = (long) Math.ceil(missing / tokensPerNano);
            }
            long remaining = remaining(deadline);
            if (remaining <= 0 || waitNanos > remaining) {
                throw new EmbeddingRateLimitException("等待向量化 token 配额超时");
            }
            TimeUnit.NANOSECONDS.sleep(Math.min(waitNanos, remaining));
        }
    }

    private void refillTokens(long now) {
        long elapsed = Math.max(0L, now - lastTokenRefillNanos);
        double refill = elapsed * (tokensPerMinute / 60_000_000_000D);
        availableTokens = Math.min(tokensPerMinute, availableTokens + refill);
        lastTokenRefillNanos = now;
    }

    private void acquirePermit(long deadline) throws InterruptedException, EmbeddingRateLimitException {
        long remaining = remaining(deadline);
        if (remaining <= 0 || !concurrency.tryAcquire(remaining, TimeUnit.NANOSECONDS)) {
            throw new EmbeddingRateLimitException("等待向量化并发许可超时");
        }
    }

    private void reserveRateSlot(long deadline) throws InterruptedException, EmbeddingRateLimitException {
        while (true) {
            long waitNanos;
            synchronized (rateLock) {
                long now = System.nanoTime();
                long scheduled = Math.max(now, nextRequestNanos);
                waitNanos = scheduled - now;
                if (waitNanos <= 0) {
                    nextRequestNanos = scheduled + intervalNanos;
                    return;
                }
            }
            long remaining = remaining(deadline);
            if (remaining <= 0 || waitNanos > remaining) {
                throw new EmbeddingRateLimitException("等待向量化速率许可超时");
            }
            TimeUnit.NANOSECONDS.sleep(Math.min(waitNanos, remaining));
        }
    }

    private long deadline() {
        long now = System.nanoTime();
        long deadline = now + maxWaitNanos;
        return deadline < now ? Long.MAX_VALUE : deadline;
    }

    private long remaining(long deadline) {
        long remaining = deadline - System.nanoTime();
        return Math.max(0L, remaining);
    }
}
