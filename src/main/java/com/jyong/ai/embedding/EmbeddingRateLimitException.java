package com.jyong.ai.embedding;

/** 限流等待超时，交由上层任务决定暂停或稍后重试。 */
public class EmbeddingRateLimitException extends Exception {
    public EmbeddingRateLimitException(String message) {
        super(message);
    }
}
