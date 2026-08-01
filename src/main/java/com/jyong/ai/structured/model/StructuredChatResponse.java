package com.jyong.ai.structured.model;

/**
 * 类型安全的结构化输出结果。
 *
 * @param <T> 调用方声明的目标 Java 类型
 */
public final class StructuredChatResponse<T> {
    private final T data;
    private final String provider;
    private final String model;
    private final int attempts;

    public StructuredChatResponse(T data, String provider, String model, int attempts) {
        this.data = data;
        this.provider = provider;
        this.model = model;
        this.attempts = attempts;
    }

    public T getData() { return data; }
    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public int getAttempts() { return attempts; }
}
