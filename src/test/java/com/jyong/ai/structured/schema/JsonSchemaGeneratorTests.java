package com.jyong.ai.structured.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jyong.ai.structured.schema.fixture.SchemaRoot;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonSchemaGeneratorTests {
    private final JsonSchemaGenerator generator = new JsonSchemaGenerator(new ObjectMapper());

    @Test
    void generatesDeterministicSchemaForNestedRecursiveBean() {
        JsonNode schema = generator.generate(SchemaRoot.class);

        assertThat(schema.path("$schema").asText()).isEqualTo("https://json-schema.org/draft/2020-12/schema");
        assertThat(schema.path("$ref").asText()).isEqualTo("#/$defs/SchemaRoot");
        JsonNode root = schema.path("$defs").path("SchemaRoot");
        assertThat(root.path("type").asText()).isEqualTo("object");
        assertThat(root.path("additionalProperties").asBoolean()).isFalse();
        assertThat(root.path("required")).extracting(JsonNode::asText)
                .containsExactly("child", "children", "scores", "status", "title");
        assertThat(root.path("properties").path("status").path("enum"))
                .extracting(JsonNode::asText).containsExactly("DRAFT", "READY");
        JsonNode children = root.path("properties").path("children");
        assertThat(children.path("type").asText()).isEqualTo("array");
        assertThat(children.path("minItems").asInt()).isEqualTo(1);
        assertThat(children.path("maxItems").asInt()).isEqualTo(3);
        assertThat(children.path("items").path("$ref").asText()).isEqualTo("#/$defs/SchemaRoot");
        assertThat(root.path("properties").path("child").path("$ref").asText())
                .isEqualTo("#/$defs/SchemaChild");
        assertThat(root.path("properties").path("scores").path("additionalProperties").path("type").asText())
                .isEqualTo("integer");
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
}
