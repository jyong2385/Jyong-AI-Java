package com.jyong.ai.document.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.service.DocumentSummaryService;
import com.jyong.ai.document.validation.InvalidDocumentSummaryRequestException;
import com.jyong.ai.structured.exception.StructuredOutputException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DocumentSummaryController.class)
class DocumentSummaryControllerTests {
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @MockBean private DocumentSummaryService service;

    @Test
    void returnsGeneratedSummary() throws Exception {
        DocumentSummaryResponse response = mapper.readValue(resource("expected-response.json"), DocumentSummaryResponse.class);
        given(service.summarize(any(DocumentSummaryRequest.class))).willReturn(response);
        mockMvc.perform(post("/api/ai/document-summary").contentType(MediaType.APPLICATION_JSON)
                        .content(resource("request.json")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docSummary").value(response.getDocSummary()))
                .andExpect(jsonPath("$.sectionTree[0].sectionNodeId").value("chapter-1"));
    }

    @Test
    void rejectsMissingTree() throws Exception {
        mockMvc.perform(post("/api/ai/document-summary").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sectionNodeContents\":[]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void mapsSemanticInputError() throws Exception {
        given(service.summarize(any())).willThrow(new InvalidDocumentSummaryRequestException("节点无效"));
        performValid().andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void mapsUnsafeModelOutputToBadGateway() throws Exception {
        given(service.summarize(any())).willThrow(new DocumentSummaryGenerationException("内部模型原文"));
        performValid().andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_INVALID_SUMMARY_RESPONSE"))
                .andExpect(jsonPath("$.message").value("AI 未返回符合约束的文档摘要"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("内部模型原文"))));
    }

    @Test
    void mapsExhaustedStructuredOutputWithoutLeakingModelContent() throws Exception {
        given(service.summarize(any())).willThrow(new StructuredOutputException(
                "内部模型原文 secret-output", 3, null));

        performValid().andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_INVALID_STRUCTURED_OUTPUT"))
                .andExpect(jsonPath("$.message").value("AI 未返回符合约束的 JSON"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret-output"))));
    }

    private org.springframework.test.web.servlet.ResultActions performValid() throws Exception {
        return mockMvc.perform(post("/api/ai/document-summary").contentType(MediaType.APPLICATION_JSON)
                .content(resource("request.json")));
    }

    private String resource(String file) throws Exception {
        return StreamUtils.copyToString(new ClassPathResource("test-data/document-summary/" + file).getInputStream(), StandardCharsets.UTF_8);
    }
}
