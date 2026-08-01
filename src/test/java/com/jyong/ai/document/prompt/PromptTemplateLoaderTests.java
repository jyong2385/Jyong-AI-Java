package com.jyong.ai.document.prompt;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PromptTemplateLoaderTests {
    @Test
    void rendersOptimizedPromptWithExactlyOneInput() {
        String input = "{\"sentinel\":\"值\"}";
        String prompt = new PromptTemplateLoader().renderDocumentSummaryPrompt(input);
        assertThat(prompt).containsOnlyOnce(input)
                .doesNotContain("{{DOCUMENT_SUMMARY_INPUT_JSON}}")
                .contains("叶子节点", "逐字符", "自底向上", "未提供可归纳内容",
                        "200", "300", "合法 JSON", "不得引入");
    }
}
