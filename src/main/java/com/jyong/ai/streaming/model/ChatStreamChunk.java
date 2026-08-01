package com.jyong.ai.streaming.model;

import java.util.Objects;

/**
 * 单次模型尝试中已确认可交付给调用方的文本增量。
 *
 * <p>片段保留供应商、模型和尝试次数，避免调用方在重试或多供应商场景中将不同响应混合展示。</p>
 */
public final class ChatStreamChunk {

    private final String content;
    private final String provider;
    private final String model;
    private final int attempt;

    public ChatStreamChunk(String content, String provider, String model, int attempt) {
        this.content = Objects.requireNonNull(content, "content 不能为空");
        this.provider = Objects.requireNonNull(provider, "provider 不能为空");
        this.model = Objects.requireNonNull(model, "model 不能为空");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt 必须大于等于 1");
        }
        this.attempt = attempt;
    }

    public String getContent() {
        return content;
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public int getAttempt() {
        return attempt;
    }
}
