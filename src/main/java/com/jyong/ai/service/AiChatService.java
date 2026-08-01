package com.jyong.ai.service;

import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.model.StructuredChatResponse;

public interface AiChatService {
    ChatResponse chat(String message);

    /** 根据调用方给出的 Java 类型生成并校验 JSON 结构化输出。 */
    default <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
        throw new InvalidStructuredOutputRequestException("当前 AI 服务不支持结构化输出");
    }
}
