package com.jyong.ai.document.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.prompt.PromptTemplateLoader;
import com.jyong.ai.document.validation.DocumentSummaryValidator;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.springframework.stereotype.Service;

@Service
public class AiDocumentSummaryService implements DocumentSummaryService {
    private final DocumentSummaryValidator validator;
    private final PromptTemplateLoader promptLoader;
    private final ObjectMapper objectMapper;
    private final AiChatService aiChatService;

    public AiDocumentSummaryService(DocumentSummaryValidator validator, PromptTemplateLoader promptLoader,
                                    ObjectMapper objectMapper, AiChatService aiChatService) {
        this.validator = validator; this.promptLoader = promptLoader;
        this.objectMapper = objectMapper; this.aiChatService = aiChatService;
    }

    @Override
    public DocumentSummaryResponse summarize(DocumentSummaryRequest request) {
        validator.validateRequest(request);
        try {
            String inputJson = objectMapper.writeValueAsString(request);
            StructuredChatResponse<DocumentSummaryResponse> aiResponse = aiChatService.chat(
                    promptLoader.renderDocumentSummaryPrompt(inputJson), DocumentSummaryResponse.class);
            DocumentSummaryResponse result = aiResponse.getData();
            validator.validateResponse(request, result);
            return result;
        } catch (JsonProcessingException exception) {
            throw new DocumentSummaryGenerationException("AI 未返回有效的文档摘要结果", exception);
        }
    }
}
