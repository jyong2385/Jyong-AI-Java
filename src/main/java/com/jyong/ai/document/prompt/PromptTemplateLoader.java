package com.jyong.ai.document.prompt;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class PromptTemplateLoader {
    private static final String PATH = "prompts/document-summary/document-summary-prompt.txt";
    private static final String PLACEHOLDER = "{{DOCUMENT_SUMMARY_INPUT_JSON}}";

    public String renderDocumentSummaryPrompt(String inputJson) {
        try {
            String template = StreamUtils.copyToString(new ClassPathResource(PATH).getInputStream(), StandardCharsets.UTF_8);
            int first = template.indexOf(PLACEHOLDER);
            if (first < 0 || first != template.lastIndexOf(PLACEHOLDER)) {
                throw new IllegalStateException("文档摘要提示词必须包含且仅包含一个输入占位符");
            }
            return template.substring(0, first) + inputJson + template.substring(first + PLACEHOLDER.length());
        } catch (IOException exception) {
            throw new IllegalStateException("无法加载文档摘要提示词", exception);
        }
    }
}
