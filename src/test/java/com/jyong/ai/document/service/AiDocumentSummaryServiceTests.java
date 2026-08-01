package com.jyong.ai.document.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;
import com.jyong.ai.document.model.DocumentSummaryRequest;
import com.jyong.ai.document.model.DocumentSummaryResponse;
import com.jyong.ai.document.prompt.PromptTemplateLoader;
import com.jyong.ai.document.validation.DocumentSummaryValidator;
import com.jyong.ai.model.ChatResponse;
import com.jyong.ai.service.AiChatService;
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
        RecordingAiService ai = new RecordingAiService(resource("model-response.json"));
        AiDocumentSummaryService service = service(ai);
        DocumentSummaryResponse response = service.summarize(request());
        DocumentSummaryResponse expected = mapper.readValue(resource("expected-response.json"), DocumentSummaryResponse.class);
        assertThat(ai.calls).isEqualTo(1);
        assertThat(ai.prompt).contains("chapter-1", "sectionNodeContents");
        assertThat(mapper.writeValueAsString(response)).isEqualTo(mapper.writeValueAsString(expected));
    }

    @Test
    void rejectsNonJsonModelResponse() throws Exception {
        assertThatThrownBy(() -> service(new RecordingAiService("not json")).summarize(request()))
                .isInstanceOf(DocumentSummaryGenerationException.class)
                .hasMessage("AI 未返回有效的文档摘要结果");
    }

    @Test
    void rejectsChangedLeafSummary() throws Exception {
        String changed = resource("model-response.json").replace(
                "研发人员应及时形成真实、完整的研发记录。", "被模型修改");
        assertThatThrownBy(() -> service(new RecordingAiService(changed)).summarize(request()))
                .isInstanceOf(DocumentSummaryGenerationException.class)
                .hasMessage("AI 返回的文档摘要不符合结构约束");
    }

    @Test
    void rejectsUnexpectedModelFields() throws Exception {
        String changed = resource("model-response.json").replaceFirst(
                "\\{", "{\"sectionNodeContents\":[{\"contents\":[\"不得输出\"]}],");
        assertThatThrownBy(() -> service(new RecordingAiService(changed)).summarize(request()))
                .isInstanceOf(DocumentSummaryGenerationException.class)
                .hasMessage("AI 未返回有效的文档摘要结果");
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
        private final String output;
        private int calls;
        private String prompt;
        private RecordingAiService(String output) { this.output = output; }
        @Override public ChatResponse chat(String message) {
            calls++; prompt = message;
            return new ChatResponse(output, "test", "test-model");
        }
    }
}
