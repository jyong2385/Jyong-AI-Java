package com.jyong.ai.embedding;

/**
 * 向量模型暂时不可用的失败，例如 429、超时或临时 5xx。
 * 只有明确标记为该类型的异常才会自动重试，避免参数和鉴权错误被放大。
 */
public class EmbeddingTransientException extends Exception {
    public EmbeddingTransientException(String message) {
        super(message);
    }

    public EmbeddingTransientException(String message, Throwable cause) {
        super(message, cause);
    }
}
