package com.jyong.ai;

import com.jyong.ai.config.AiProperties;
import com.jyong.ai.config.EmbeddingRateLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({AiProperties.class, EmbeddingRateLimitProperties.class})
public class JyongAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(JyongAiApplication.class, args);
    }
}
