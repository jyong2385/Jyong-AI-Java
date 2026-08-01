package com.jyong.ai.service;

import com.jyong.ai.model.ChatResponse;

public interface AiChatService {
    ChatResponse chat(String message);
}
