package com.jyong.ai.structured.schema;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import com.fasterxml.jackson.databind.exc.InvalidDefinitionException;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import javax.validation.constraints.Size;
import com.jyong.ai.structured.validation.constraint.CodePointSize;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 使用 Jackson 可见属性生成项目所需的 JSON Schema 子集。
 * Schema 与实际反序列化共享字段命名规则，避免反射字段名和 JSON 字段名不一致。
 */
@Component
public class JsonSchemaGenerator {
    private static final String DRAFT = "https://json-schema.org/draft/2020-12/schema";

    private final ObjectMapper objectMapper;

    public JsonSchemaGenerator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public JsonNode generate(Class<?> responseType) {
        if (responseType == null || responseType == Object.class) {
            throw unsupported("不支持没有确定结构的 Object 类型");
        }
        if (responseType.isInterface() || Modifier.isAbstract(responseType.getModifiers())) {
            throw unsupported("结构化输出必须使用具体类型");
        }

        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("$schema", DRAFT);
        ObjectNode definitions = objectMapper.createObjectNode();
        Map<Class<?>, String> registered = new HashMap<>();
        JsonNode root = schemaFor(objectMapper.constructType(responseType), definitions, registered);
        mergeRoot(schema, root);
        if (definitions.size() > 0) {
            schema.set("$defs", definitions);
        }
        for (Map.Entry<Class<?>, String> entry : registered.entrySet()) {
            verifyDeserializable(entry.getKey(), definitions.path(entry.getValue()), schema);
        }
        return schema;
    }

    private JsonNode schemaFor(JavaType type, ObjectNode definitions, Map<Class<?>, String> registered) {
        Class<?> raw = type.getRawClass();
        if (raw == Object.class) throw unsupported("不支持无法确定具体结构的 Object 属性");
        if (raw == String.class || raw == Character.class || raw == char.class) return type("string");
        if (raw == Boolean.class || raw == boolean.class) return type("boolean");
        if (isInteger(raw)) return type("integer");
        if (isNumber(raw)) return type("number");
        if (raw.isEnum()) return enumSchema(raw);
        if (raw.isArray()) {
            ObjectNode array = type("array");
            array.set("items", schemaFor(type.getContentType(), definitions, registered));
            return array;
        }
        if (Collection.class.isAssignableFrom(raw)) {
            if (type.getContentType() == null || type.getContentType().getRawClass() == Object.class) {
                throw unsupported("集合必须声明明确的元素类型");
            }
            ObjectNode array = type("array");
            array.set("items", schemaFor(type.getContentType(), definitions, registered));
            return array;
        }
        if (Map.class.isAssignableFrom(raw)) {
            if (type.getKeyType() == null || type.getKeyType().getRawClass() != String.class
                    || type.getContentType() == null || type.getContentType().getRawClass() == Object.class) {
                throw unsupported("Map 必须声明 String 键和明确的值类型");
            }
            ObjectNode map = type("object");
            map.set("additionalProperties", schemaFor(type.getContentType(), definitions, registered));
            return map;
        }
        JsonNode reference = beanReference(type, definitions, registered);
        if (raw.getAnnotation(JsonSchemaNullable.class) != null) {
            reference = nullable(reference);
        }
        return reference;
    }

    private JsonNode beanReference(JavaType type, ObjectNode definitions, Map<Class<?>, String> registered) {
        Class<?> raw = type.getRawClass();
        String definitionName = registered.get(raw);
        if (definitionName == null) {
            // 使用完整类名作为定义键，避免不同包或不同外部类中的同名 DTO 相互覆盖。
            definitionName = raw.getName();
            registered.put(raw, definitionName);
            // 先放入占位定义，再展开属性；递归树再次遇到本类型时只生成 $ref，避免无限递归。
            ObjectNode definition = type("object");
            definitions.set(definitionName, definition);
            definition.put("additionalProperties", false);
            ObjectNode properties = objectMapper.createObjectNode();
            ArrayNode required = objectMapper.createArrayNode();

            BeanDescription description = objectMapper.getDeserializationConfig().introspect(type);
            List<BeanPropertyDefinition> beanProperties = new ArrayList<>(description.findProperties());
            beanProperties.sort(Comparator.comparing(BeanPropertyDefinition::getName));
            for (BeanPropertyDefinition property : beanProperties) {
                if (!property.couldDeserialize() || property.getPrimaryMember() == null) continue;
                JsonNode propertySchema = schemaFor(property.getPrimaryType(), definitions, registered);
                applySize(raw, property, propertySchema);
                if (hasAnnotation(raw, property, JsonSchemaNullable.class)) {
                    propertySchema = nullable(propertySchema);
                }
                properties.set(property.getName(), propertySchema);
                // 结构化输出强调字段完整性，因此 Jackson 可反序列化属性默认全部必填。
                if (!hasAnnotation(raw, property, JsonSchemaOptional.class)) {
                    required.add(property.getName());
                }
            }
            if (properties.size() == 0) throw unsupported("类型没有可反序列化的属性: " + raw.getName());
            definition.set("properties", properties);
            definition.set("required", required);
        }
        ObjectNode reference = objectMapper.createObjectNode();
        reference.put("$ref", "#/$defs/" + definitionName);
        return reference;
    }

    private void applySize(Class<?> beanType, BeanPropertyDefinition property, JsonNode schema) {
        if (!(schema instanceof ObjectNode)) return;
        Size size = property.getPrimaryMember().getAnnotation(Size.class);
        if (size == null) size = fieldAnnotation(beanType, property.getInternalName());
        CodePointSize codePointSize = property.getPrimaryMember().getAnnotation(CodePointSize.class);
        if (codePointSize == null) codePointSize = fieldAnnotation(beanType, property.getInternalName(), CodePointSize.class);
        if (size == null && codePointSize == null) return;
        ObjectNode objectSchema = (ObjectNode) schema;
        String kind = objectSchema.path("type").asText();
        if ("string".equals(kind)) {
            int minimum = codePointSize == null ? size.min() : codePointSize.min();
            int maximum = codePointSize == null ? size.max() : codePointSize.max();
            objectSchema.put("minLength", minimum);
            if (maximum != Integer.MAX_VALUE) objectSchema.put("maxLength", maximum);
        } else if ("array".equals(kind)) {
            if (size == null) return;
            objectSchema.put("minItems", size.min());
            if (size.max() != Integer.MAX_VALUE) objectSchema.put("maxItems", size.max());
        }
    }

    private <A extends java.lang.annotation.Annotation> boolean hasAnnotation(
            Class<?> beanType, BeanPropertyDefinition property, Class<A> annotationType) {
        return property.getPrimaryMember().getAnnotation(annotationType) != null
                || fieldAnnotation(beanType, property.getInternalName(), annotationType) != null;
    }

    private <A extends java.lang.annotation.Annotation> A fieldAnnotation(
            Class<?> beanType, String fieldName, Class<A> annotationType) {
        Class<?> current = beanType;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(fieldName).getAnnotation(annotationType);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private Size fieldAnnotation(Class<?> beanType, String fieldName) {
        Class<?> current = beanType;
        while (current != null && current != Object.class) {
            try {
                Field field = current.getDeclaredField(fieldName);
                return field.getAnnotation(Size.class);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private ObjectNode enumSchema(Class<?> enumType) {
        ObjectNode schema = type("string");
        ArrayNode values = objectMapper.createArrayNode();
        for (Object value : enumType.getEnumConstants()) {
            JsonNode serialized = objectMapper.valueToTree(value);
            if (!serialized.isTextual()) {
                throw unsupported("枚举必须序列化为字符串: " + enumType.getName());
            }
            // 通过注入的 ObjectMapper 获取真实 JSON 值，支持 @JsonProperty、@JsonValue 和自定义规则。
            values.add(serialized.asText());
        }
        schema.set("enum", values);
        return schema;
    }

    private void verifyDeserializable(Class<?> type, JsonNode definition, JsonNode rootSchema) {
        try {
            // 使用符合 Schema 的最小样例实际执行反序列化，验证 creator 与对象结构确实兼容。
            JsonNode sample = sampleValue(definition, rootSchema, new HashSet<String>());
            objectMapper.treeToValue(sample, type);
        } catch (InvalidDefinitionException exception) {
            throw unsupported("类型无法被 Jackson 反序列化: " + type.getName());
        } catch (JsonProcessingException exception) {
            throw unsupported("类型无法按生成的 Schema 反序列化: " + type.getName());
        }
    }

    private JsonNode sampleValue(JsonNode definition, JsonNode rootSchema, Set<String> references) {
        if (definition.path("anyOf").isArray() && definition.path("anyOf").size() > 0) {
            return sampleValue(definition.path("anyOf").get(0), rootSchema, references);
        }
        if (definition.has("$ref")) {
            String reference = definition.path("$ref").asText();
            if (!references.add(reference)) throw unsupported("递归类型没有可终止的 JSON 结构");
            JsonNode sample = sampleValue(rootSchema.at(reference.substring(1)), rootSchema, references);
            references.remove(reference);
            return sample;
        }
        String kind = definition.path("type").asText();
        if ("object".equals(kind)) {
            ObjectNode object = objectMapper.createObjectNode();
            JsonNode properties = definition.path("properties");
            for (JsonNode required : definition.path("required")) {
                object.set(required.asText(), sampleValue(
                        properties.path(required.asText()), rootSchema, references));
            }
            return object;
        }
        if ("array".equals(kind)) {
            ArrayNode array = objectMapper.createArrayNode();
            int minimum = definition.path("minItems").asInt(0);
            for (int index = 0; index < minimum; index++) {
                array.add(sampleValue(definition.path("items"), rootSchema, references));
            }
            return array;
        }
        if (definition.path("enum").isArray() && definition.path("enum").size() > 0) {
            return definition.path("enum").get(0);
        }
        if ("string".equals(kind)) {
            int minimum = definition.path("minLength").asInt(0);
            return objectMapper.getNodeFactory().textNode(repeat('x', minimum));
        }
        if ("integer".equals(kind)) return objectMapper.getNodeFactory().numberNode(0);
        if ("number".equals(kind)) return objectMapper.getNodeFactory().numberNode(0.0);
        if ("boolean".equals(kind)) return objectMapper.getNodeFactory().booleanNode(false);
        throw unsupported("无法为类型生成反序列化预检样例");
    }

    private String repeat(char value, int count) {
        StringBuilder result = new StringBuilder(count);
        for (int index = 0; index < count; index++) result.append(value);
        return result.toString();
    }

    private void mergeRoot(ObjectNode target, JsonNode root) {
        root.fields().forEachRemaining(entry -> target.set(entry.getKey(), entry.getValue()));
    }

    private ObjectNode type(String name) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", name);
        return schema;
    }

    private ObjectNode nullable(JsonNode schema) {
        ObjectNode nullable = objectMapper.createObjectNode();
        ArrayNode alternatives = objectMapper.createArrayNode();
        alternatives.add(schema);
        alternatives.add(type("null"));
        nullable.set("anyOf", alternatives);
        return nullable;
    }

    private boolean isInteger(Class<?> type) {
        return type == byte.class || type == short.class || type == int.class || type == long.class
                || type == Byte.class || type == Short.class || type == Integer.class || type == Long.class
                || type == BigInteger.class;
    }

    private boolean isNumber(Class<?> type) {
        return type == float.class || type == double.class || type == Float.class || type == Double.class
                || type == BigDecimal.class || Number.class == type;
    }

    private JsonSchemaGenerationException unsupported(String message) {
        return new JsonSchemaGenerationException(message);
    }
}
