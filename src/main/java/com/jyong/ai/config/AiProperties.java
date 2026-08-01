package com.jyong.ai.config;

import com.jyong.ai.structured.model.StructuredResponseFormat;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import javax.validation.Valid;
import javax.validation.constraints.Max;
import javax.validation.constraints.AssertTrue;
import javax.validation.constraints.Min;

@ConfigurationProperties(prefix = "ai")
@Validated
public class AiProperties {

    private String provider = "mock";
    private OpenAiCompatible openaiCompatible = new OpenAiCompatible();
    @Valid
    private Streaming streaming = new Streaming();
    @Valid
    private StructuredOutput structuredOutput = new StructuredOutput();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public OpenAiCompatible getOpenaiCompatible() {
        return openaiCompatible;
    }

    public void setOpenaiCompatible(OpenAiCompatible openaiCompatible) {
        this.openaiCompatible = openaiCompatible;
    }

    public StructuredOutput getStructuredOutput() { return structuredOutput; }
    public void setStructuredOutput(StructuredOutput structuredOutput) {
        this.structuredOutput = structuredOutput;
    }

    public Streaming getStreaming() {
        return streaming;
    }

    public void setStreaming(Streaming streaming) {
        this.streaming = streaming;
    }

    public static class OpenAiCompatible {
        private String baseUrl = "https://api.openai.com";
        private String apiKey = "";
        private String model = "gpt-3.5-turbo";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 30000;
        private int streamReadTimeoutMs = 300000;

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public int getConnectTimeoutMs() { return connectTimeoutMs; }
        public void setConnectTimeoutMs(int connectTimeoutMs) { this.connectTimeoutMs = connectTimeoutMs; }
        public int getReadTimeoutMs() { return readTimeoutMs; }
        public void setReadTimeoutMs(int readTimeoutMs) { this.readTimeoutMs = readTimeoutMs; }
        public int getStreamReadTimeoutMs() { return streamReadTimeoutMs; }
        public void setStreamReadTimeoutMs(int streamReadTimeoutMs) {
            this.streamReadTimeoutMs = streamReadTimeoutMs;
        }
    }

    public static class StructuredOutput {
        @Min(value = 1, message = "结构化输出最少尝试 1 次")
        @Max(value = 5, message = "结构化输出最多尝试 5 次")
        private int maxAttempts = 3;
        private StructuredResponseFormat responseFormat = StructuredResponseFormat.JSON_OBJECT;

        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public StructuredResponseFormat getResponseFormat() { return responseFormat; }
        public void setResponseFormat(StructuredResponseFormat responseFormat) {
            this.responseFormat = responseFormat;
        }
    }

    public static class Streaming {
        @Min(value = 0, message = "SSE 超时不能小于 0")
        private long sseTimeoutMs = 0;
        @Min(value = 1, message = "流式执行器核心线程数最少为 1")
        private int corePoolSize = 2;
        @Min(value = 1, message = "流式执行器最大线程数最少为 1")
        private int maxPoolSize = 8;
        @Min(value = 0, message = "流式执行器队列容量不能小于 0")
        private int queueCapacity = 32;

        public long getSseTimeoutMs() { return sseTimeoutMs; }
        public void setSseTimeoutMs(long sseTimeoutMs) { this.sseTimeoutMs = sseTimeoutMs; }
        public int getCorePoolSize() { return corePoolSize; }
        public void setCorePoolSize(int corePoolSize) { this.corePoolSize = corePoolSize; }
        public int getMaxPoolSize() { return maxPoolSize; }
        public void setMaxPoolSize(int maxPoolSize) { this.maxPoolSize = maxPoolSize; }
        public int getQueueCapacity() { return queueCapacity; }
        public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }

        @AssertTrue(message = "流式执行器最大线程数不能小于核心线程数")
        public boolean isThreadPoolRangeValid() {
            return maxPoolSize >= corePoolSize;
        }
    }
}
