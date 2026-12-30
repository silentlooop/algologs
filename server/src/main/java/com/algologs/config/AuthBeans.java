package com.algologs.config;

import com.algologs.auth.EmailSender;
import com.algologs.auth.LoggingEmailSender;
import com.algologs.auth.ResendEmailSender;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The outside services sign-in depends on. */
@Configuration(proxyBeanMethods = false)
public class AuthBeans {

    @Bean
    public EmailSender emailSender(AuthProperties properties) {
        String key = properties.resendApiKey();
        return key == null || key.isBlank()
                ? new LoggingEmailSender()
                : new ResendEmailSender(key, properties.emailFrom());
    }

    /** Google's public signing keys, fetched and cached on demand. */
    @Bean
    public GooglePublicKeysManager googlePublicKeys() {
        return new GooglePublicKeysManager(new NetHttpTransport(), GsonFactory.getDefaultInstance());
    }

    @Bean
    public GoogleIdTokenVerifier googleIdTokenVerifier(GooglePublicKeysManager keys, AuthProperties properties) {
        String clientId = properties.googleClientId();
        return new GoogleIdTokenVerifier.Builder(keys)
                .setAudience(List.of(clientId == null ? "" : clientId))
                .build();
    }
}
