package com.jyong.ai.structured.exception;

/** 调用方提供的结构化输出参数或目标类型不合法。 */
public class InvalidStructuredOutputRequestException extends RuntimeException {
    public InvalidStructuredOutputRequestException(String message) {
        super(message);
    }

    public InvalidStructuredOutputRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
