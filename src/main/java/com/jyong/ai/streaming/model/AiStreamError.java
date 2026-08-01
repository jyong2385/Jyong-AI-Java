package com.jyong.ai.streaming.model;

import java.util.Objects;

/**
 * 可安全暴露给流式调用方的错误信息。
 *
 * <p>该模型只承载稳定错误码和面向用户的消息，刻意不保留上游响应、密钥或异常堆栈，
 * 防止流式通道绕过常规 HTTP 错误脱敏边界。</p>
 */
public final class AiStreamError {

    private final String code;
    private final String message;

    public AiStreamError(String code, String message) {
        this.code = Objects.requireNonNull(code, "code 不能为空");
        this.message = Objects.requireNonNull(message, "message 不能为空");
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
