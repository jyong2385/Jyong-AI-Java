package com.jyong.ai.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** 为阻塞式上游流读取提供独立、有界的工作线程池。 */
@Configuration
public class AiStreamingConfig {

    @Bean(name = "aiStreamingTaskExecutor")
    public ThreadPoolTaskExecutor aiStreamingTaskExecutor(AiProperties properties) {
        AiProperties.Streaming streaming = properties.getStreaming();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(streaming.getCorePoolSize());
        executor.setMaxPoolSize(streaming.getMaxPoolSize());
        executor.setQueueCapacity(streaming.getQueueCapacity());
        executor.setThreadNamePrefix("ai-stream-");
        return executor;
    }
}
