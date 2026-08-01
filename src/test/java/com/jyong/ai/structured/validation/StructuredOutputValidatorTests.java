package com.jyong.ai.structured.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.structured.schema.JsonSchemaGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.validation.Validation;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StructuredOutputValidatorTests {
    private ObjectMapper mapper;
    private StructuredOutputValidator validator;
    private JsonNode schema;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        schema = new JsonSchemaGenerator(mapper).generate(ValidationResponse.class);
        validator = new StructuredOutputValidator(mapper, Validation.buildDefaultValidatorFactory().getValidator());
    }

    @Test
    void parsesOneCompleteValidObject() {
        ValidationResponse result = validator.parseAndValidate(validJson(), ValidationResponse.class, schema);
        assertThat(result.getName()).isEqualTo("摘要");
        assertThat(result.getState()).isEqualTo(State.READY);
        assertThat(result.getTags()).containsExactly("AI");
    }

    @Test
    void rejectsEmptyMarkdownAndMalformedContent() {
        assertError(" ", StructuredOutputErrorType.EMPTY_CONTENT);
        assertError("```json\n" + validJson() + "\n```", StructuredOutputErrorType.INVALID_JSON);
        assertError("{\"name\":", StructuredOutputErrorType.INVALID_JSON);
    }

    @Test
    void rejectsTrailingExplanation() {
        assertError(validJson() + "\n生成完成", StructuredOutputErrorType.TRAILING_CONTENT);
    }

    @Test
    void rejectsUnknownAndMissingFields() {
        assertError(validJson().replace("}", ",\"extra\":true}"), StructuredOutputErrorType.UNKNOWN_FIELD);
        assertError("{\"state\":\"READY\",\"tags\":[\"AI\"]}", StructuredOutputErrorType.MISSING_REQUIRED);
    }

    @Test
    void rejectsWrongTypesEnumsAndCollectionItems() {
        assertError("{\"name\":1,\"state\":\"READY\",\"tags\":[\"AI\"]}",
                StructuredOutputErrorType.TYPE_MISMATCH);
        assertError("{\"name\":\"摘要\",\"state\":\"SECRET_VALUE\",\"tags\":[\"AI\"]}",
                StructuredOutputErrorType.INVALID_ENUM);
        assertError("{\"name\":\"摘要\",\"state\":\"READY\",\"tags\":[1]}",
                StructuredOutputErrorType.TYPE_MISMATCH);
    }

    @Test
    void appliesSchemaSizeAndBeanValidation() {
        assertError("{\"name\":\"摘要\",\"state\":\"READY\",\"tags\":[]}",
                StructuredOutputErrorType.SIZE_VIOLATION);
        assertError("{\"name\":\"   \",\"state\":\"READY\",\"tags\":[\"AI\"]}",
                StructuredOutputErrorType.BEAN_VALIDATION);
    }

    private void assertError(String content, StructuredOutputErrorType expected) {
        assertThatThrownBy(() -> validator.parseAndValidate(content, ValidationResponse.class, schema))
                .isInstanceOfSatisfying(StructuredOutputValidationException.class,
                        exception -> assertThat(exception.getErrorType()).isEqualTo(expected))
                .hasMessageNotContaining("生成完成")
                .hasMessageNotContaining("extra")
                .hasMessageNotContaining("SECRET_VALUE")
                .hasMessageNotContaining("摘要");
    }

    private String validJson() {
        return "{\"name\":\"摘要\",\"state\":\"READY\",\"tags\":[\"AI\"]}";
    }

    public static class ValidationResponse {
        @NotBlank
        private String name;
        private State state;
        @Size(min = 1, max = 2)
        private List<String> tags;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public State getState() { return state; }
        public void setState(State state) { this.state = state; }
        public List<String> getTags() { return tags; }
        public void setTags(List<String> tags) { this.tags = tags; }
    }

    public enum State { DRAFT, READY }
}
