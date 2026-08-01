package com.jyong.ai.exception;

import org.springframework.http.HttpStatus;

public class AiServiceException extends RuntimeException {

    private final String code;
    private final HttpStatus httpStatus;

    public AiServiceException(String code, String message, HttpStatus httpStatus, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public String getCode() { return code; }
    public HttpStatus getHttpStatus() { return httpStatus; }
}
