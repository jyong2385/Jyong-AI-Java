package com.jyong.ai.structured.validation;

/** 单次模型输出没有通过 JSON 或对象约束校验。 */
public class StructuredOutputValidationException extends RuntimeException {
    private final StructuredOutputErrorType errorType;

    public StructuredOutputValidationException(StructuredOutputErrorType errorType) {
        super("结构化输出校验失败: " + errorType.name());
        this.errorType = errorType;
    }

    public StructuredOutputValidationException(StructuredOutputErrorType errorType, Throwable cause) {
        super("结构化输出校验失败: " + errorType.name(), cause);
        this.errorType = errorType;
    }

    public StructuredOutputErrorType getErrorType() {
        return errorType;
    }
}
