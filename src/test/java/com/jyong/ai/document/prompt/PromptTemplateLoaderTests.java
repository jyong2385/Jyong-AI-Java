package com.jyong.ai.document.prompt;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PromptTemplateLoaderTests {
    @Test
    void storesDocumentSummaryPromptAsMarkdownResource() {
        ClassLoader classLoader = PromptTemplateLoaderTests.class.getClassLoader();

        assertThat(classLoader.getResource(
                "prompts/document-summary/document-summary-prompt.md")).isNotNull();
        assertThat(classLoader.getResource(
                "prompts/document-summary/document-summary-prompt.txt")).isNull();
    }

    @Test
    void rendersOptimizedPromptWithExactlyOneInput() {
        String input = "{\"sentinel\":\"值\"}";
        String prompt = new PromptTemplateLoader().renderDocumentSummaryPrompt(input);
        assertThat(prompt).containsOnlyOnce(input)
                .doesNotContain("{{DOCUMENT_SUMMARY_INPUT_JSON}}")
                .contains("docSummary 必须", "sectionSummaries", "允许省略", "只生成非叶子节点",
                        "自底向上", "200", "300", "合法 JSON", "不得引入")
                .doesNotContain("输出 sectionTree", "全部非叶子摘要已填写", "未提供可归纳内容");
    }
}
