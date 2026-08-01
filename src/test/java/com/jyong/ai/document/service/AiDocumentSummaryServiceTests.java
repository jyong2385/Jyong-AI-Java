package com.jyong.ai.document.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.jyong.ai.document.model.DocumentSummaryModelResponse;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.model.GeneratedSectionSummary;
import com.jyong.ai.document.prompt.PromptTemplateLoader;
import com.jyong.ai.document.validation.DocumentSummaryValidator;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiDocumentSummaryServiceTests {
    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Test
    void mergesPartialSummaryWithOneTypedAiCall() throws Exception {
        RecordingAiService ai = new RecordingAiService(
                mapper.readValue(resource("model-response.json"), DocumentSummaryModelResponse.class));
        AiDocumentSummaryService service = service(ai);
        DocumentSummaryResponse response = service.summarize(request());
        DocumentSummaryResponse expected = mapper.readValue(
                resource("expected-response.json"), DocumentSummaryResponse.class);
        assertThat(ai.structuredCalls).isEqualTo(1);
        assertThat(ai.textCalls).isZero();
        assertThat(ai.responseType).isEqualTo(DocumentSummaryModelResponse.class);
        assertThat(ai.prompt).contains("chapter-1", "sectionNodeContents");
        assertThat(mapper.writeValueAsString(response)).isEqualTo(mapper.writeValueAsString(expected));
        assertThat(response.getSectionTree().get(1).getChildren().get(0).getSummary()).isEmpty();
    }

    @Test
    void rejectsNonJsonModelResponse() throws Exception {
        assertThatThrownBy(() -> service(new RecordingAiService(
                new StructuredOutputException("大模型未返回符合约束的 JSON", 3, null))).summarize(request()))
                .isInstanceOf(StructuredOutputException.class)
                .hasMessage("大模型未返回符合约束的 JSON");
    }

    @Test
    void acceptsEmptyNodeListAndIgnoresLeafSummary() throws Exception {
        DocumentSummaryResponse empty = service(new RecordingAiService(generated())).summarize(request());
        assertThat(empty.getSectionTree().get(0).getSummary()).isEmpty();

        DocumentSummaryResponse leaf = service(new RecordingAiService(
                generated(item("section-1-1", "模型试图覆盖")))).summarize(request());
        assertThat(leaf.getSectionTree().get(0).getChildren().get(0).getSummary())
                .isEqualTo("研发人员应及时形成真实、完整的研发记录。");
    }

    private AiDocumentSummaryService service(AiChatService ai) {
        return new AiDocumentSummaryService(new DocumentSummaryValidator(), new PromptTemplateLoader(),
                mapper, ai, new DocumentSummaryMerger());
    }

    private DocumentSummaryRequest request() throws Exception {
        return mapper.readValue(resource("request.json"), DocumentSummaryRequest.class);
    }

    private String resource(String file) throws Exception {
        return StreamUtils.copyToString(new ClassPathResource(
                "test-data/document-summary/" + file).getInputStream(), StandardCharsets.UTF_8);
    }

    private static class RecordingAiService implements AiChatService {
        private final DocumentSummaryModelResponse output;
        private final RuntimeException failure;
        private int textCalls;
        private int structuredCalls;
        private String prompt;
        private Class<?> responseType;
        private RecordingAiService(DocumentSummaryModelResponse output) {
            this.output = output;
            this.failure = null;
        }
        private RecordingAiService(RuntimeException failure) {
            this.output = null;
            this.failure = failure;
        }
        @Override public com.jyong.ai.model.ChatResponse chat(String message) {
            textCalls++;
            throw new AssertionError("文档摘要不应再调用文本接口");
        }
        @Override public <T> StructuredChatResponse<T> chat(String message, Class<T> responseType) {
            structuredCalls++; prompt = message; this.responseType = responseType;
            if (failure != null) throw failure;
            return new StructuredChatResponse<>(responseType.cast(output), "test", "test-model", 1);
        }
    }

    private DocumentSummaryModelResponse generated(GeneratedSectionSummary... items) {
        DocumentSummaryModelResponse response = new DocumentSummaryModelResponse();
        response.setDocSummary("全文摘要");
        response.setSectionSummaries(items.length == 0
                ? Collections.<GeneratedSectionSummary>emptyList() : Arrays.asList(items));
        return response;
    }

    private GeneratedSectionSummary item(String id, String summary) {
        GeneratedSectionSummary item = new GeneratedSectionSummary();
        item.setSectionNodeId(id);
        item.setSummary(summary);
        return item;
    }
}
