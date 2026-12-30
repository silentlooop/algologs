package com.algologs.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS for the REST API: only {@code algologs.cors.allowed-origins} (Vercel frontend + localhost). Keep them
 * exact: requests carry cookies, so a wildcard over a shared domain would trust every site on it. The same list
 * guards {@code /ws} (see {@link WebSocketConfig}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AnalysisProperties.class) // also available in @WebMvcTest slices
public class CorsConfig implements WebMvcConfigurer {

    private final AnalysisProperties properties;

    public CorsConfig(AnalysisProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns(properties.cors().allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "X-Requested-With")
                .allowCredentials(true)
                .exposedHeaders("Location", "Retry-After", "X-RateLimit-Remaining")
                .maxAge(3600);
    }
}
