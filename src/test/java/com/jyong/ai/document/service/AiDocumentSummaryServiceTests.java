package com.jyong.ai.document.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.prompt.PromptTemplateLoader;
import com.jyong.ai.document.validation.DocumentSummaryValidator;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.structured.exception.StructuredOutputException;
import com.jyong.ai.structured.model.StructuredChatResponse;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StreamUtils;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiDocumentSummaryServiceTests {
    private final ObjectMapper mapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Test
    void generatesValidatedSummaryWithOneAiCall() throws Exception {
        RecordingAiService ai = new RecordingAiService(
                mapper.readValue(resource("model-response.json"), DocumentSummaryResponse.class));
        AiDocumentSummaryService service = service(ai);
        DocumentSummaryResponse response = service.summarize(request());
        DocumentSummaryResponse expected = mapper.readValue(resource("expected-response.json"), DocumentSummaryResponse.class);
        assertThat(ai.structuredCalls).isEqualTo(1);
        assertThat(ai.textCalls).isZero();
        assertThat(ai.prompt).contains("chapter-1", "sectionNodeContents");
        assertThat(mapper.writeValueAsString(response)).isEqualTo(mapper.writeValueAsString(expected));
    }

    @Test
    void rejectsNonJsonModelResponse() throws Exception {
        assertThatThrownBy(() -> service(new RecordingAiService(
                new StructuredOutputException("大模型未返回符合约束的 JSON", 3, null))).summarize(request()))
                .isInstanceOf(StructuredOutputException.class)
                .hasMessage("大模型未返回符合约束的 JSON");
    }

    @Test
    void rejectsChangedLeafSummary() throws Exception {
        String changed = resource("model-response.json").replace(
                "研发人员应及时形成真实、完整的研发记录。", "被模型修改");
        assertThatThrownBy(() -> service(new RecordingAiService(
                mapper.readValue(changed, DocumentSummaryResponse.class))).summarize(request()))
                .isInstanceOf(DocumentSummaryGenerationException.class)
                .hasMessage("AI 返回的文档摘要不符合结构约束");
    }

    private AiDocumentSummaryService service(AiChatService ai) {
        return new AiDocumentSummaryService(new DocumentSummaryValidator(), new PromptTemplateLoader(), mapper, ai);
    }

    private DocumentSummaryRequest request() throws Exception {
        return mapper.readValue(resource("request.json"), DocumentSummaryRequest.class);
    }

    private String resource(String file) throws Exception {
        return StreamUtils.copyToString(new ClassPathResource(
                "test-data/document-summary/" + file).getInputStream(), StandardCharsets.UTF_8);
    }

    private static class RecordingAiService implements AiChatService {
        private final DocumentSummaryResponse output;
        private final RuntimeException failure;
        private int textCalls;
        private int structuredCalls;
        private String prompt;
        private RecordingAiService(DocumentSummaryResponse output) {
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
            structuredCalls++; prompt = message;
            if (failure != null) throw failure;
            return new StructuredChatResponse<>(responseType.cast(output), "test", "test-model", 1);
        }
    }
}
