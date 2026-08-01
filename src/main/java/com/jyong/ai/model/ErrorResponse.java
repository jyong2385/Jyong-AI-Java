package com.jyong.ai.model;

import java.time.Instant;

public class ErrorResponse {

    private final String code;
    private final String message;
    private final Instant timestamp;

    public ErrorResponse(String code, String message, Instant timestamp) {
        this.code = code;
        this.message = message;
        this.timestamp = timestamp;
    }

    public String getCode() { return code; }
    public String getMessage() { return message; }
    public Instant getTimestamp() { return timestamp; }
}
