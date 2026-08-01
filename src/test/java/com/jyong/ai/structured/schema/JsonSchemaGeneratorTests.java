package com.jyong.ai.structured.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.structured.schema.fixture.SchemaRoot;
import com.jyong.ai.structured.schema.fixture.CollisionRoot;
import com.jyong.ai.document.model.DocumentSummaryModelResponse;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonSchemaGeneratorTests {
    private final JsonSchemaGenerator generator = new JsonSchemaGenerator(new ObjectMapper());

    @Test
    void generatesDeterministicSchemaForNestedRecursiveBean() {
        JsonNode schema = generator.generate(SchemaRoot.class);

        assertThat(schema.path("$schema").asText()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.path("$ref").asText()).isEqualTo(ref(SchemaRoot.class));
        JsonNode root = schema.at(ref(SchemaRoot.class).substring(1));
        assertThat(root.path("type").asText()).isEqualTo("object");
        assertThat(root.path("additionalProperties").asBoolean()).isFalse();
        assertThat(root.path("required")).extracting(JsonNode::asText)
                .containsExactly("child", "children", "labels", "scores", "status", "title");
        assertThat(root.path("properties").path("status").path("enum"))
                .extracting(JsonNode::asText).containsExactly("DRAFT", "READY");
        JsonNode children = root.path("properties").path("children");
        assertThat(children.path("type").asText()).isEqualTo("array");
        assertThat(children.path("maxItems").asInt()).isEqualTo(3);
        assertThat(children.path("items").path("$ref").asText()).isEqualTo(ref(SchemaRoot.class));
        assertThat(root.path("properties").path("child").path("$ref").asText())
                .isEqualTo(ref(com.jyong.ai.structured.schema.fixture.SchemaChild.class));
        assertThat(root.path("properties").path("scores").path("additionalProperties").path("type").asText())
                .isEqualTo("integer");
        assertThat(root.path("properties").path("labels").path("minItems").asInt()).isEqualTo(1);
        assertThat(root.path("properties").path("labels").path("maxItems").asInt()).isEqualTo(2);
        assertThat(generator.generate(SchemaRoot.class)).isEqualTo(schema);
    }

    @Test
    void rejectsTypesWithoutAConcreteSchema() {
        assertThatThrownBy(() -> generator.generate(Object.class))
                .isInstanceOf(JsonSchemaGenerationException.class)
                .hasMessageContaining("不支持");
        assertThatThrownBy(() -> generator.generate(Runnable.class))
                .isInstanceOf(JsonSchemaGenerationException.class)
                .hasMessageContaining("具体类型");
    }

    @Test
    void keepsDefinitionsDistinctForClassesWithTheSameSimpleName() {
        JsonNode schema = generator.generate(CollisionRoot.class);
        String firstRef = schema.at(schema.path("$ref").asText().substring(1))
                .path("properties").path("first").path("$ref").asText();
        String secondRef = schema.at(schema.path("$ref").asText().substring(1))
                .path("properties").path("second").path("$ref").asText();

        assertThat(firstRef).isNotEqualTo(secondRef);
        assertThat(schema.at(firstRef.substring(1)).path("properties").has("firstValue")).isTrue();
        assertThat(schema.at(secondRef.substring(1)).path("properties").has("secondValue")).isTrue();
    }

    @Test
    void usesJacksonSerializedEnumValues() {
        JsonNode schema = generator.generate(AnnotatedEnumResponse.class);
        JsonNode root = schema.at(schema.path("$ref").asText().substring(1));
        assertThat(root.path("properties").path("state").path("enum"))
                .extracting(JsonNode::asText).containsExactly("draft", "ready");
    }

    @Test
    void rejectsConcreteBeansThatJacksonCannotConstruct() {
        assertThatThrownBy(() -> generator.generate(NoCreatorResponse.class))
                .isInstanceOf(JsonSchemaGenerationException.class)
                .hasMessageContaining("反序列化");
    }

    @Test
    void keepsGeneratedSummaryItemFieldsOptionalAndNullable() {
        JsonNode schema = generator.generate(DocumentSummaryModelResponse.class);
        JsonNode root = schema.at(schema.path("$ref").asText().substring(1));
        JsonNode item = root.path("properties").path("sectionSummaries").path("items");
        JsonNode itemValue = item.path("anyOf").get(0);
        JsonNode itemDefinition = schema.at(itemValue.path("$ref").asText().substring(1));

        assertThat(item.path("anyOf").get(1).path("type").asText()).isEqualTo("null");
        assertThat(itemDefinition.path("required")).isEmpty();
        assertThat(itemDefinition.path("properties").path("sectionNodeId")
                .path("anyOf").get(1).path("type").asText()).isEqualTo("null");
        assertThat(itemDefinition.path("properties").path("summary")
                .path("anyOf").get(1).path("type").asText()).isEqualTo("null");
    }

    public static class AnnotatedEnumResponse {
        private AnnotatedState state;
        public AnnotatedState getState() { return state; }
        public void setState(AnnotatedState state) { this.state = state; }
    }

    public enum AnnotatedState {
        @JsonProperty("draft") DRAFT,
        @JsonProperty("ready") READY
    }

    public static class NoCreatorResponse {
        private String value;
        public NoCreatorResponse(String value) { this.value = value; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }

    private String ref(Class<?> type) {
        return "#/$defs/" + type.getName();
    }
}
