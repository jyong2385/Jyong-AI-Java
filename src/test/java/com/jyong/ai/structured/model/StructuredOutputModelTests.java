package com.jyong.ai.structured.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredOutputModelTests {

    @Test
    void carriesTypedDataAndAttemptMetadata() {
        StructuredChatResponse<ExampleData> response = new StructuredChatResponse<>(
                new ExampleData("结果"), "provider", "model", 2);

        assertThat(response.getData().getValue()).isEqualTo("结果");
        assertThat(response.getProvider()).isEqualTo("provider");
        assertThat(response.getModel()).isEqualTo("model");
        assertThat(response.getAttempts()).isEqualTo(2);
        assertThat(AiResponseType.values()).containsExactly(AiResponseType.TEXT, AiResponseType.JSON);
    }

    private static class ExampleData {
        private final String value;

        private ExampleData(String value) {
            this.value = value;
        }

        private String getValue() {
            return value;
        }
    }
}
