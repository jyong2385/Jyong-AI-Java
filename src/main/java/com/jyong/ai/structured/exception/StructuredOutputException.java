package com.jyong.ai.structured.exception;

/** 模型在有限尝试次数内始终没有返回符合约束的 JSON。 */
public class StructuredOutputException extends RuntimeException {
    private final int attempts;

    public StructuredOutputException(String message, int attempts, Throwable cause) {
        super(message, cause);
        this.attempts = attempts;
    }

    public int getAttempts() {
        return attempts;
    }
}
