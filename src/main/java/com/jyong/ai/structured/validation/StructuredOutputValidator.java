package com.jyong.ai.structured.validation;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.validation.ConstraintViolation;
import javax.validation.Validator;
import java.io.IOException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** 对模型 JSON 执行语法、Schema、Jackson 和 Bean Validation 四层校验。 */
@Component
public class StructuredOutputValidator {
    private final ObjectMapper objectMapper;
    private final Validator beanValidator;

    public StructuredOutputValidator(ObjectMapper objectMapper, Validator beanValidator) {
        this.objectMapper = objectMapper;
        this.beanValidator = beanValidator;
    }

    public <T> T parseAndValidate(String content, Class<T> responseType, JsonNode schema) {
        if (!StringUtils.hasText(content)) throw failure(StructuredOutputErrorType.EMPTY_CONTENT);
        JsonNode value = parseSingleValue(content);
        validateNode(value, schema, schema);
        try {
            // 使用独立 reader 强制拒绝未知字段，不受项目全局 Jackson 宽松配置影响。
            T result = objectMapper.readerFor(responseType)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(value);
            Set<ConstraintViolation<T>> violations = beanValidator.validate(result);
            if (!violations.isEmpty()) throw failure(StructuredOutputErrorType.BEAN_VALIDATION);
            return result;
        } catch (StructuredOutputValidationException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new StructuredOutputValidationException(StructuredOutputErrorType.TYPE_MISMATCH, exception);
        }
    }

    private JsonNode parseSingleValue(String content) {
        try (JsonParser parser = objectMapper.getFactory().createParser(content)) {
            JsonNode value = objectMapper.readTree(parser);
            if (value == null) throw failure(StructuredOutputErrorType.INVALID_JSON);
            try {
                if (parser.nextToken() != null) throw failure(StructuredOutputErrorType.TRAILING_CONTENT);
            } catch (IOException exception) {
                // 根 JSON 已经完整读取，此后无论出现第二个 JSON 值还是普通文字，都属于尾随内容。
                throw new StructuredOutputValidationException(
                        StructuredOutputErrorType.TRAILING_CONTENT, exception);
            }
            return value;
        } catch (StructuredOutputValidationException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new StructuredOutputValidationException(StructuredOutputErrorType.INVALID_JSON, exception);
        }
    }

    private void validateNode(JsonNode value, JsonNode definition, JsonNode rootSchema) {
        if (definition.path("anyOf").isArray()) {
            validateAnyOf(value, definition.path("anyOf"), rootSchema);
            return;
        }
        if (definition.has("$ref")) {
            String reference = definition.path("$ref").asText();
            JsonNode resolved = reference.startsWith("#/") ? rootSchema.at(reference.substring(1)) : null;
            if (resolved == null || resolved.isMissingNode()) throw failure(StructuredOutputErrorType.TYPE_MISMATCH);
            validateNode(value, resolved, rootSchema);
            return;
        }

        String type = definition.path("type").asText();
        if (!matchesType(value, type)) throw failure(StructuredOutputErrorType.TYPE_MISMATCH);
        if ("object".equals(type)) validateObject(value, definition, rootSchema);
        if ("array".equals(type)) validateArray(value, definition, rootSchema);
        if ("string".equals(type)) validateString(value, definition);
        validateEnum(value, definition);
    }

    private void validateAnyOf(JsonNode value, JsonNode alternatives, JsonNode rootSchema) {
        for (JsonNode alternative : alternatives) {
            try {
                validateNode(value, alternative, rootSchema);
                return;
            } catch (StructuredOutputValidationException ignored) {
                // 任意一个分支满足即可；全部不满足时统一返回类型错误，避免泄露模型内容。
            }
        }
        throw failure(StructuredOutputErrorType.TYPE_MISMATCH);
    }

    private void validateObject(JsonNode value, JsonNode definition, JsonNode rootSchema) {
        JsonNode properties = definition.path("properties");
        Set<String> allowed = new HashSet<>();
        if (properties.isObject()) properties.fieldNames().forEachRemaining(allowed::add);

        for (JsonNode required : definition.path("required")) {
            if (!value.has(required.asText()) || value.get(required.asText()).isNull()) {
                throw failure(StructuredOutputErrorType.MISSING_REQUIRED);
            }
        }

        Iterator<Map.Entry<String, JsonNode>> fields = value.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (allowed.contains(field.getKey())) {
                validateNode(field.getValue(), properties.get(field.getKey()), rootSchema);
            } else if (definition.path("additionalProperties").isObject()) {
                validateNode(field.getValue(), definition.path("additionalProperties"), rootSchema);
            } else if (!definition.path("additionalProperties").asBoolean(true)) {
                throw failure(StructuredOutputErrorType.UNKNOWN_FIELD);
            }
        }
    }

    private void validateArray(JsonNode value, JsonNode definition, JsonNode rootSchema) {
        if (definition.has("minItems") && value.size() < definition.path("minItems").asInt()) {
            throw failure(StructuredOutputErrorType.SIZE_VIOLATION);
        }
        if (definition.has("maxItems") && value.size() > definition.path("maxItems").asInt()) {
            throw failure(StructuredOutputErrorType.SIZE_VIOLATION);
        }
        for (JsonNode item : value) validateNode(item, definition.path("items"), rootSchema);
    }

    private void validateString(JsonNode value, JsonNode definition) {
        int length = value.asText().codePointCount(0, value.asText().length());
        if (definition.has("minLength") && length < definition.path("minLength").asInt()) {
            throw failure(StructuredOutputErrorType.SIZE_VIOLATION);
        }
        if (definition.has("maxLength") && length > definition.path("maxLength").asInt()) {
            throw failure(StructuredOutputErrorType.SIZE_VIOLATION);
        }
    }

    private void validateEnum(JsonNode value, JsonNode definition) {
        if (!definition.path("enum").isArray()) return;
        for (JsonNode candidate : definition.path("enum")) {
            if (candidate.equals(value)) return;
        }
        throw failure(StructuredOutputErrorType.INVALID_ENUM);
    }

    private boolean matchesType(JsonNode value, String type) {
        if ("object".equals(type)) return value.isObject();
        if ("array".equals(type)) return value.isArray();
        if ("string".equals(type)) return value.isTextual();
        if ("integer".equals(type)) return value.isIntegralNumber();
        if ("number".equals(type)) return value.isNumber();
        if ("boolean".equals(type)) return value.isBoolean();
        if ("null".equals(type)) return value.isNull();
        return false;
    }

    private StructuredOutputValidationException failure(StructuredOutputErrorType type) {
        return new StructuredOutputValidationException(type);
    }
}
