package com.jyong.ai.config;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Configuration
public class RestTemplateConfig {

    @Bean
    public RestTemplate aiRestTemplate(RestTemplateBuilder builder, AiProperties properties) {
        AiProperties.OpenAiCompatible config = properties.getOpenaiCompatible();
        return builder
                .setConnectTimeout(Duration.ofMillis(config.getConnectTimeoutMs()))
                .setReadTimeout(Duration.ofMillis(config.getReadTimeoutMs()))
                .build();
    }

    /** 流式读取允许较长的上游静默时间，避免改变普通 JSON 调用的超时边界。 */
    @Bean
    public RestTemplate aiStreamingRestTemplate(RestTemplateBuilder builder, AiProperties properties) {
        AiProperties.OpenAiCompatible config = properties.getOpenaiCompatible();
        return builder
                .setConnectTimeout(Duration.ofMillis(config.getConnectTimeoutMs()))
                .setReadTimeout(Duration.ofMillis(config.getStreamReadTimeoutMs()))
                .build();
    }
}
