package com.jyong.ai.document.exception;

public class DocumentSummaryGenerationException extends RuntimeException {
    public DocumentSummaryGenerationException(String message) { super(message); }
    public DocumentSummaryGenerationException(String message, Throwable cause) { super(message, cause); }
}
