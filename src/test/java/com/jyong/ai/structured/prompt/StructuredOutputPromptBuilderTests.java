package com.jyong.ai.structured.prompt;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredOutputPromptBuilderTests {
    private final StructuredOutputPromptBuilder builder = new StructuredOutputPromptBuilder(new ObjectMapper());

    @Test
    void buildsInitialAndSafeRetryPrompts() {
        String initial = builder.initial("生成结果", new ObjectMapper().createObjectNode().put("type", "object"));
        String retry = builder.retry("生成结果", new ObjectMapper().createObjectNode().put("type", "object"),
                "UNKNOWN_FIELD");

        assertThat(initial).contains("生成结果", "JSON Schema", "禁止输出 Markdown", "\"type\" : \"object\"");
        assertThat(retry).contains("生成结果", "UNKNOWN_FIELD", "重新生成完整 JSON")
                .doesNotContain("Exception", "stack trace");
    }
}
