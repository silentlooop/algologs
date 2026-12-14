package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.config.AnalysisProperties;
import com.algologs.config.AsyncConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Bean wiring with the real application.yml, without Docker or network. */
class LlmWiringTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AnalysisProperties.class)
    @Import({AsyncConfig.class, GeminiLlmClient.class, LlmInsightService.class})
    static class LlmSlice {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
            .withUserConfiguration(LlmSlice.class);

    @Test
    void startsWithoutApiKey_andLlmIsDisabled() {
        runner.withPropertyValues("algologs.llm.api-key=").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).doesNotHaveBean(LlmClient.class);
            assertThat(ctx.getBean(LlmInsightService.class).isEnabled()).isFalse();
        });
    }

    @Test
    void withApiKey_createsGeminiClient() {
        runner.withPropertyValues("algologs.llm.api-key=test-key").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).hasSingleBean(GeminiLlmClient.class);
            assertThat(ctx.getBean(LlmInsightService.class).isEnabled()).isTrue();
        });
    }

    @Test
    void llmExecutorDoesNotReplaceBootsDefaultTaskExecutor() {
        runner.run(ctx -> {
            assertThat(ctx).hasBean(AsyncConfig.LLM_EXECUTOR);
            assertThat(ctx).hasBean("applicationTaskExecutor");
        });
    }
}
