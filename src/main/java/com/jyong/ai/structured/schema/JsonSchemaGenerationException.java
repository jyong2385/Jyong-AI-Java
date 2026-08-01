package com.jyong.ai.structured.schema;

import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;

/** 目标 Java 类型无法转换成当前工具支持的 JSON Schema。 */
public class JsonSchemaGenerationException extends InvalidStructuredOutputRequestException {
    public JsonSchemaGenerationException(String message) {
        super(message);
    }
}
