package com.jyong.ai.streaming.sse;

import java.util.Objects;

/**
 * 一个 SSE 帧中的数据字段。
 *
 * <p>数据保持原文，不在协议层解析为 OpenAI 或其他供应商的 JSON，
 * 使同一解析器可用于任何基于 SSE 的上游协议。</p>
 */
public final class SseEvent {

    private final String data;

    public SseEvent(String data) {
        this.data = Objects.requireNonNull(data, "data 不能为空");
    }

    public String getData() {
        return data;
    }
}
