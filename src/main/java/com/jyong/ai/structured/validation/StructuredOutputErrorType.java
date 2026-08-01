package com.jyong.ai.structured.validation;

/** 可安全写入重试提示词的结构化输出错误分类。 */
public enum StructuredOutputErrorType {
    EMPTY_CONTENT,
    INVALID_JSON,
    TRAILING_CONTENT,
    TYPE_MISMATCH,
    UNKNOWN_FIELD,
    MISSING_REQUIRED,
    INVALID_ENUM,
    SIZE_VIOLATION,
    BEAN_VALIDATION
}
