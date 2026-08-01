package com.jyong.ai.exception;

import com.jyong.ai.model.ErrorResponse;
import com.jyong.ai.document.exception.DocumentSummaryGenerationException;
import com.jyong.ai.document.validation.InvalidDocumentSummaryRequestException;
import com.jyong.ai.structured.exception.InvalidStructuredOutputRequestException;
import com.jyong.ai.structured.exception.StructuredOutputException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;
import java.util.Comparator;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .sorted(Comparator.comparing(FieldError::getField)
                        .thenComparing(error -> String.valueOf(error.getDefaultMessage())))
                .map(FieldError::getDefaultMessage)
                .findFirst()
                .orElse("请求参数无效");
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadable(HttpMessageNotReadableException exception) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求体格式错误");
    }

    @ExceptionHandler(AiServiceException.class)
    public ResponseEntity<ErrorResponse> handleAiService(AiServiceException exception) {
        return error(exception.getHttpStatus(), exception.getCode(), exception.getMessage());
    }

    @ExceptionHandler(InvalidDocumentSummaryRequestException.class)
    public ResponseEntity<ErrorResponse> handleInvalidDocument(InvalidDocumentSummaryRequestException exception) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", exception.getMessage());
    }

    @ExceptionHandler(DocumentSummaryGenerationException.class)
    public ResponseEntity<ErrorResponse> handleInvalidSummary(DocumentSummaryGenerationException exception) {
        return error(HttpStatus.BAD_GATEWAY, "AI_INVALID_SUMMARY_RESPONSE", "AI 未返回符合约束的文档摘要");
    }

    @ExceptionHandler(InvalidStructuredOutputRequestException.class)
    public ResponseEntity<ErrorResponse> handleInvalidStructuredRequest(
            InvalidStructuredOutputRequestException exception) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_STRUCTURED_OUTPUT_REQUEST", exception.getMessage());
    }

    @ExceptionHandler(StructuredOutputException.class)
    public ResponseEntity<ErrorResponse> handleStructuredOutput(StructuredOutputException exception) {
        return error(HttpStatus.BAD_GATEWAY, "AI_INVALID_STRUCTURED_OUTPUT", "AI 未返回符合约束的 JSON");
    }

    private ResponseEntity<ErrorResponse> error(HttpStatus status, String code, String message) {
        // SSE 请求在流建立前失败时仍需返回既有 JSON 错误体，不能被 Accept:text/event-stream 变成空 400。
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorResponse(code, message, Instant.now()));
    }
}
