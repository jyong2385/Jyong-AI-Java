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
    private final Object rateLock = new Object();
    private long nextRequestNanos;

    public InMemoryEmbeddingRateLimiter(double requestsPerSecond, int maxConcurrentRequests,
                                        Duration maxWait) {
        if (Double.isNaN(requestsPerSecond) || Double.isInfinite(requestsPerSecond)
                || requestsPerSecond <= 0) {
            throw new IllegalArgumentException("requestsPerSecond 必须大于 0");
        }
        if (maxConcurrentRequests <= 0) {
            throw new IllegalArgumentException("maxConcurrentRequests 必须大于 0");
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
    }

    @Override
    public <T> T execute(Callable<T> action) throws Exception {
        if (action == null) {
            throw new IllegalArgumentException("action 不能为空");
        }
        boolean acquired = false;
        long deadline = deadline();
        try {
            acquirePermit(deadline);
            acquired = true;
            reserveRateSlot(deadline);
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
