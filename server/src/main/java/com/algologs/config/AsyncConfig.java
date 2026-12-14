package com.algologs.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Dedicated executors, so slow LLM calls never compete with the web or worker threads. */
@Configuration(proxyBeanMethods = false)
public class AsyncConfig {

    public static final String LLM_EXECUTOR = "llmExecutor";

    /**
     * Runs LLM calls. Bounded: when saturated the submission is rejected and the analysis simply
     * proceeds without AI insights.
     *
     * <p>{@code defaultCandidate = false}: it is injected only by qualifier, and it does not make
     * Spring Boot back off from its own {@code applicationTaskExecutor}.
     */
    @Bean(name = LLM_EXECUTOR, defaultCandidate = false)
    public ThreadPoolTaskExecutor llmExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("llm-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(50);
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }
}
