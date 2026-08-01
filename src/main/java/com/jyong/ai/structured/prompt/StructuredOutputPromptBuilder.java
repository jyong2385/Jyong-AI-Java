package com.jyong.ai.structured.prompt;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import org.springframework.stereotype.Component;

/** 集中构造首次结构约束和格式纠错提示，避免业务代码重复拼接协议。 */
@Component
public class StructuredOutputPromptBuilder {
    private final ObjectMapper objectMapper;

    public StructuredOutputPromptBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String initial(String message, JsonNode schema) {
        return message + constraints(schema);
    }

    public String retry(String message, JsonNode schema, String errorType) {
        return message + "\n\n上一次输出未通过结构校验，错误类型：" + errorType
                + "。请根据以下约束重新生成完整 JSON，不要解释或局部修补。" + constraints(schema);
    }

    private String constraints(JsonNode schema) {
        try {
            return "\n\n返回要求：只能输出一个完整 JSON 对象；禁止输出 Markdown 代码围栏、解释或前后缀。"
                    + "\nJSON Schema：\n" + objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(schema);
        } catch (JsonProcessingException exception) {
            throw new InvalidStructuredOutputRequestException("JSON Schema 无法序列化", exception);
        }
    }
}
