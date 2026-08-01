package com.jyong.ai;

import com.jyong.ai.config.AiProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AiProperties.class)
public class JyongAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(JyongAiApplication.class, args);
    }
}
