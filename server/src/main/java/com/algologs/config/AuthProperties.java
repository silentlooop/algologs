package com.algologs.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Sign-in settings ({@code algologs.auth.*}). Secrets come from the environment. */
@Validated
@ConfigurationProperties(prefix = "algologs.auth")
public record AuthProperties(
        /* HS256 key for access tokens. No default: startup fails without one. */
        @NotBlank @Size(min = 32) String jwtSecret,
        /* Empty disables Google sign-in (every ID token is rejected). */
        String googleClientId,
        /* Empty prints sign-in codes to the log instead of emailing them. */
        String resendApiKey,
        String emailFrom) {}
