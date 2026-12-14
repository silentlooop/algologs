package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import com.algologs.config.RateLimitConfig;
import com.algologs.exception.RateLimitExceededException;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    static RateLimiter limiter(int perMinute, int perDay) {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.rateLimit()).thenReturn(new AnalysisProperties.RateLimit(perMinute, perDay, 1));
        return new RateLimiter(new RateLimitConfig().analysisRateLimit(props), props);
    }

    @Test
    void allowsFivePerMinuteThenRejectsWithRetryAfter() {
        RateLimiter limiter = limiter(5, 50);
        for (int i = 0; i < 5; i++) {
            limiter.consume("1.2.3.4");
        }
        assertThatThrownBy(() -> limiter.consume("1.2.3.4"))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e -> {
                    org.assertj.core.api.Assertions.assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L);
                    org.assertj.core.api.Assertions.assertThat(e.getMessage())
                            .contains("5 analyses per minute and 50 per day");
                });
    }

    @Test
    void limitsArePerIp() {
        RateLimiter limiter = limiter(1, 50);
        limiter.consume("1.1.1.1");
        assertThatCode(() -> limiter.consume("2.2.2.2")).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.consume("1.1.1.1")).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void dailyLimitAppliesEvenWhenMinuteLimitHasRoom() {
        RateLimiter limiter = limiter(100, 3);
        for (int i = 0; i < 3; i++) {
            limiter.consume("1.1.1.1");
        }
        assertThatThrownBy(() -> limiter.consume("1.1.1.1"))
                .isInstanceOfSatisfying(RateLimitExceededException.class, e ->
                        org.assertj.core.api.Assertions.assertThat(e.getRetryAfterSeconds()).isGreaterThan(60));
    }
}
