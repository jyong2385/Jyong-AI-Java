package com.jyong.ai.config;

import com.jyong.ai.JyongAiApplication;
import com.jyong.ai.service.AiChatService;
import com.jyong.ai.service.impl.MockAiChatService;
import com.jyong.ai.service.impl.OpenAiCompatibleChatService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiCompatibleConfigurationTests {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withUserConfiguration(JyongAiApplication.class);

    @Test
    void selectsMockProviderByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AiChatService.class);
            assertThat(context).hasSingleBean(MockAiChatService.class);
        });
    }

    @Test
    void selectsOpenAiCompatibleProviderWhenConfigured() {
        contextRunner.withPropertyValues(
                        "ai.provider=openai-compatible",
                        "ai.openai-compatible.api-key=test-key")
                .run(context -> {
                    assertThat(context).hasSingleBean(AiChatService.class);
                    assertThat(context).hasSingleBean(OpenAiCompatibleChatService.class);
                });
    }

    @Test
    void failsFastWhenOpenAiCompatibleKeyIsMissing() {
        contextRunner.withPropertyValues("ai.provider=openai-compatible")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class)
                            .hasStackTraceContaining("AI_API_KEY must be configured when ai.provider=openai-compatible");
                });
    }
}
