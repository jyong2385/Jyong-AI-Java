# Structured AI Output Design

## 1. Goal

Extend the existing Java 8 AI client so callers can explicitly request either plain text or a typed JSON result. JSON mode must use a caller-provided Java response class to generate JSON Schema, constrain the model request, strictly parse and validate the response, and retry a bounded number of times when the returned JSON is invalid.

The implementation is intended as reusable reference code. Runtime capabilities belong under `src/main`; `src/test` contains only tests, fixtures, and test doubles. Important decisions and non-obvious control flow must have concise Chinese comments.

## 2. Public API

Keep the current text API backward compatible:

```java
ChatResponse chat(String message);
```

Add a typed JSON API:

```java
<T> StructuredChatResponse<T> chat(String message, Class<T> responseType);
```

`Class<T>` is mandatory in JSON mode. It serves three purposes:

1. Generate a JSON Schema sent as an output constraint.
2. Deserialize model output into a known Java type.
3. Apply strict Jackson and Bean Validation checks before returning data.

The reusable schema utility is public application code:

```java
JsonNode JsonSchemaGenerator.generate(Class<?> responseType);
```

## 3. Architecture

The implementation separates transport from structured-output orchestration:

- `AiChatService` remains the caller-facing interface and exposes text and typed JSON operations.
- `OpenAiCompatibleChatService` performs HTTP transport. Text mode sends the existing request. JSON mode receives structured request options and adds an OpenAI-compatible `response_format` payload.
- `StructuredOutputService` owns JSON Schema generation, prompt constraints, strict parsing, Bean Validation, and bounded retry behavior.
- `JsonSchemaGenerator` converts Jackson-visible JavaBean properties into a JSON Schema object.
- `StructuredOutputValidator` strictly deserializes the JSON and validates Jakarta/Javax Bean Validation annotations.
- `StructuredChatResponse<T>` returns the typed value together with provider, model, and attempt count.

These components remain in `src/main/java` because they are production capabilities and reusable learning references.

## 4. Return Mode and Provider Compatibility

The internal request model has an explicit output mode:

```java
public enum AiResponseType {
    TEXT,
    JSON
}
```

Text mode does not generate a schema, parse JSON, or retry for formatting failures.

JSON mode sends `response_format`. OpenAI-compatible providers do not all support the same structured-output dialect, so configuration controls the wire format:

- `json-schema`: send `{type: "json_schema", json_schema: {name, strict, schema}}`.
- `json-object`: send `{type: "json_object"}` and place the generated schema in the prompt.
- `prompt-only`: omit `response_format` and rely on prompt constraints plus local validation.

The default is `json-object`, which is broadly compatible while local strict validation remains the final authority. Unsupported provider responses are surfaced as normal upstream errors; they are not mistaken for malformed model JSON.

## 5. JSON Schema Generation

`JsonSchemaGenerator` uses Jackson's property introspection so the schema follows the same property names that serialization and deserialization use. The initial supported type set is intentionally focused:

- strings, booleans, integral and decimal numbers;
- enums;
- arrays and Java collections;
- nested JavaBeans;
- maps with string keys;
- required properties derived from `@NotNull`, `@NotBlank`, and `@NotEmpty`;
- string and collection size limits derived from `@Size` where applicable.

Recursive object graphs are rejected with a stable configuration exception in the initial version. The model response DTOs in this project are trees, so `SectionNode.children` requires schema references (`$defs`/`$ref`) rather than infinite expansion. The generator therefore registers each bean definition once and reuses it through references.

Unknown Java types fail before any model call. A caller can invoke the utility directly to inspect or document the generated schema.

## 6. Input Controls

Before a JSON call:

1. `message` must contain text and stay within the existing maximum length.
2. `responseType` must be non-null and must be a concrete, deserializable class.
3. Schema generation must succeed before transport is invoked.
4. Retry count is configuration-owned, bounded to 1-5 attempts, and defaults to 3.
5. The generated prompt states that only one complete JSON value is allowed, prohibits Markdown fences and explanations, and embeds the generated schema.

Invalid caller input or an unsupported response type fails immediately and never consumes a model request.

## 7. Response Validation

Each JSON attempt follows this order:

1. Reject null or blank model content.
2. Parse exactly one JSON value; trailing non-whitespace content is invalid.
3. Require a JSON object for JavaBean response types.
4. Deserialize with `FAIL_ON_UNKNOWN_PROPERTIES` enabled regardless of global ObjectMapper settings.
5. Run Bean Validation on the resulting object, including nested `@Valid` fields.
6. Return only after every check passes.

The validator never attempts to repair JSON by deleting code fences, guessing missing braces, coercing incompatible values, or dropping unknown fields. Silent repair would conceal provider defects and could return semantically different data.

Business-specific invariant validation remains the responsibility of the calling service. For example, document-summary tree preservation continues to run after generic structured-output validation.

## 8. Retry Policy

Retries occur only when model content is syntactically invalid JSON or fails generic structural validation. Network failures, authentication failures, provider HTTP errors, and invalid caller configuration are not JSON-format retries.

The default maximum is three total attempts. On retry, the service sends:

- the original user task;
- the same JSON Schema;
- a concise validation-error category such as invalid JSON, unknown field, missing required value, or type mismatch;
- an instruction to regenerate the complete JSON object from scratch.

The retry prompt does not expose Java stack traces, credentials, headers, or internal configuration. The public terminal exception reports the attempt count and a stable error code without including the complete model output.

## 9. Error Model

Introduce stable exception categories:

- `InvalidStructuredOutputRequestException`: invalid message, response class, schema, or retry configuration; maps to HTTP 400 where exposed.
- `StructuredOutputException`: all JSON attempts were exhausted; maps to HTTP 502.
- Existing `AiServiceException`: transport, provider authentication, timeout, and upstream HTTP failures retain their existing mappings.

Logs may include a bounded diagnostic summary but must not include API keys or an unbounded model response.

## 10. Document Summary Migration

`AiDocumentSummaryService` will use the typed API:

```java
StructuredChatResponse<DocumentSummaryResponse> response =
        aiChatService.chat(prompt, DocumentSummaryResponse.class);
```

It will no longer perform its own generic Jackson parsing. It will continue to run `DocumentSummaryValidator.validateResponse` because tree identity, ordering, and leaf-summary preservation are domain rules rather than generic JSON Schema rules.

This migration gives the document-summary feature the same retry behavior without duplicating parsing logic.

## 11. Configuration

Add the following properties under `ai.structured-output`:

```yaml
ai:
  structured-output:
    max-attempts: 3
    response-format: json-object
```

Validation rules:

- `max-attempts`: 1-5;
- `response-format`: `json-schema`, `json-object`, or `prompt-only`.

No configuration contains credentials, and `application-local.yml` remains ignored.

## 12. Tests

Tests must demonstrate:

- existing text calls remain unchanged and never enter JSON validation;
- Java classes generate deterministic schemas, including nested and recursive DTOs;
- unsupported classes fail before transport;
- valid JSON is returned on the first attempt;
- malformed JSON, trailing text, unknown fields, wrong types, missing required values, and Bean Validation failures cause retries;
- a later valid response succeeds and exposes the actual attempt count;
- three invalid responses produce a safe terminal exception;
- upstream/network errors are not retried as JSON-format failures;
- document summaries use the typed API and still enforce domain tree invariants;
- Java 8 bytecode remains major version 52;
- local secrets are neither tracked nor packaged.

## 13. Non-goals

- Streaming structured output.
- Automatic semantic correction of an otherwise valid object.
- Arbitrary runtime class names supplied over the public HTTP API.
- Infinite retries.
- Provider-specific tool/function calling.
- Full implementation of every JSON Schema draft keyword.
