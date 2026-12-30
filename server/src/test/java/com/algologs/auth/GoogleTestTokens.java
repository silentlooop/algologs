package com.algologs.auth;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager;
import com.google.api.client.http.LowLevelHttpRequest;
import com.google.api.client.http.LowLevelHttpResponse;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.json.webtoken.JsonWebSignature;
import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.function.Consumer;

/** Google-style ID tokens signed with a throwaway key, and a key manager that trusts it. */
public final class GoogleTestTokens {

    private static final KeyStore.PrivateKeyEntry KEY = generateKey();

    private GoogleTestTokens() {}

    public static GooglePublicKeysManager publicKeys() {
        try {
            String pem = "-----BEGIN CERTIFICATE-----\n"
                    + Base64.getMimeEncoder().encodeToString(KEY.getCertificate().getEncoded())
                    + "\n-----END CERTIFICATE-----\n";
            String certs = GsonFactory.getDefaultInstance().toString(Map.of("test", pem));
            MockHttpTransport transport = new MockHttpTransport() {
                @Override
                public LowLevelHttpRequest buildRequest(String method, String url) {
                    return new MockLowLevelHttpRequest() {
                        @Override
                        public LowLevelHttpResponse execute() {
                            return new MockLowLevelHttpResponse().setContentType("application/json").setContent(certs);
                        }
                    };
                }
            };
            return new GooglePublicKeysManager(transport, GsonFactory.getDefaultInstance());
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A valid token for {@code test-client-id}; {@code change} can break it. */
    public static String token(String subject, String email, Consumer<GoogleIdToken.Payload> change) {
        GoogleIdToken.Payload payload = new GoogleIdToken.Payload();
        payload.setIssuer("https://accounts.google.com");
        payload.setAudience("test-client-id");
        payload.setSubject(subject);
        payload.setEmail(email);
        payload.setEmailVerified(true);
        payload.setIssuedAtTimeSeconds(Instant.now().getEpochSecond());
        payload.setExpirationTimeSeconds(Instant.now().getEpochSecond() + 600);
        payload.set("name", "Ada Lovelace");
        payload.set("picture", "https://example.com/ada.png");
        change.accept(payload);
        try {
            JsonWebSignature.Header header = new JsonWebSignature.Header();
            header.setAlgorithm("RS256");
            return JsonWebSignature.signUsingRsaSha256(
                    KEY.getPrivateKey(), GsonFactory.getDefaultInstance(), header, payload);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Google publishes its keys as certificates, so make a throwaway one with the JDK's keytool. */
    private static KeyStore.PrivateKeyEntry generateKey() {
        try {
            Path dir = Files.createTempDirectory("google-test-key");
            Path store = dir.resolve("key.p12");
            char[] password = "changeit".toCharArray();
            Process keytool = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                    "-genkeypair", "-keyalg", "RSA", "-keysize", "2048", "-alias", "test", "-dname", "CN=test",
                    "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", "changeit")
                    .inheritIO()
                    .start();
            if (keytool.waitFor() != 0) {
                throw new IllegalStateException("keytool failed");
            }
            KeyStore keys = KeyStore.getInstance(store.toFile(), password);
            Files.delete(store);
            Files.delete(dir);
            return (KeyStore.PrivateKeyEntry) keys.getEntry("test", new KeyStore.PasswordProtection(password));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
