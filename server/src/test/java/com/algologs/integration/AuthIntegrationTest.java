package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.algologs.auth.EmailSender;
import com.algologs.auth.GoogleTestTokens;
import com.algologs.config.SecurityConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Sign-in, tokens, refresh rotation and CSRF against real Postgres + Redis. */
@IntegrationTest
@AutoConfigureMockMvc
@Import(AuthIntegrationTest.TestKeys.class)
class AuthIntegrationTest {

    private static final String ORIGIN = "http://localhost:5173";

    @TestConfiguration
    static class TestKeys {
        @Bean
        @Primary
        GooglePublicKeysManager testGoogleKeys() {
            return GoogleTestTokens.publicKeys();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JwtEncoder encoder;

    @MockitoBean
    EmailSender emails;

    static String email() {
        return "u" + UUID.randomUUID() + "@example.com";
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse json(String path, String body) throws Exception {
        // A fresh client IP per call, so the per-IP cap doesn't leak between tests.
        return send(post(path)
                .header("X-Forwarded-For", UUID.randomUUID().toString().substring(0, 13))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return mapper.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse requestCode(String email) throws Exception {
        return json("/api/auth/otp/request", "{\"email\":\"" + email + "\"}");
    }

    private String sentCode(String email) {
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(emails, org.mockito.Mockito.atLeastOnce()).sendSignInCode(eq(email), code.capture());
        return code.getValue();
    }

    private MockHttpServletResponse verifyCode(String email, String code) throws Exception {
        return json("/api/auth/otp/verify", "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}");
    }

    private MockHttpServletResponse signIn(String email) throws Exception {
        requestCode(email);
        return verifyCode(email, sentCode(email));
    }

    private MockHttpServletResponse refresh(Cookie cookie) throws Exception {
        return send(post("/api/auth/refresh")
                .header("X-Requested-With", "algologs")
                .header("Origin", ORIGIN)
                .cookie(cookie));
    }

    private int meStatus(String token) throws Exception {
        return send(get("/api/me").header("Authorization", "Bearer " + token)).getStatus();
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    @Test
    void codeSignsInOnceAndSetsASafeCookie() throws Exception {
        String email = email();
        assertThat(requestCode(email.toUpperCase()).getStatus()).isEqualTo(202);
        String code = sentCode(email);

        MockHttpServletResponse ok = verifyCode(email, code);
        assertThat(ok.getStatus()).isEqualTo(200);
        assertThat(body(ok).at("/user/email").asText()).isEqualTo(email);
        assertThat(body(ok).get("expiresIn").asInt()).isEqualTo(900);
        assertThat(ok.getHeader("Set-Cookie"))
                .contains("algologs_rt=", "HttpOnly", "Secure", "SameSite=None", "Path=/api/auth", "Max-Age=2592000");
        assertThat(meStatus(body(ok).get("accessToken").asText())).isEqualTo(200);

        assertThat(body(verifyCode(email, code)).get("error").asText()).isEqualTo("OTP_EXPIRED");
    }

    @Test
    void fiveWrongCodesLockTheCode() throws Exception {
        String email = email();
        requestCode(email);
        String code = sentCode(email);

        for (int remaining = 4; remaining >= 1; remaining--) {
            JsonNode error = body(verifyCode(email, wrong(code)));
            assertThat(error.get("error").asText()).isEqualTo("OTP_INVALID");
            assertThat(error.get("remainingAttempts").asInt()).isEqualTo(remaining);
        }
        assertThat(body(verifyCode(email, wrong(code))).get("error").asText()).isEqualTo("OTP_TOO_MANY_ATTEMPTS");
        assertThat(body(verifyCode(email, code)).get("error").asText()).isEqualTo("OTP_EXPIRED");
    }

    @Test
    void resendCooldownAndHourlyCap() throws Exception {
        String email = email();
        assertThat(requestCode(email).getStatus()).isEqualTo(202);
        MockHttpServletResponse tooSoon = requestCode(email);
        assertThat(tooSoon.getStatus()).isEqualTo(429);
        assertThat(tooSoon.getHeader("Retry-After")).isNotNull();

        for (int i = 2; i <= 5; i++) {
            redis.delete("otp:cooldown:" + email);
            assertThat(requestCode(email).getStatus()).isEqualTo(202);
        }
        redis.delete("otp:cooldown:" + email);
        assertThat(requestCode(email).getStatus()).isEqualTo(429);
    }

    @Test
    void anyEmailGetsTheSameAnswer() throws Exception {
        String known = email();
        signIn(known);
        redis.delete("otp:cooldown:" + known);

        MockHttpServletResponse a = requestCode(known);
        MockHttpServletResponse b = requestCode(email());
        assertThat(a.getStatus()).isEqualTo(b.getStatus()).isEqualTo(202);
        assertThat(a.getContentAsString()).isEqualTo(b.getContentAsString());
    }

    @Test
    void googleSignInLinksToTheEmailUser() throws Exception {
        String email = email();
        long id = body(signIn(email)).at("/user/id").asLong();

        String token = GoogleTestTokens.token("sub-" + email, email, p -> {});
        MockHttpServletResponse google = json("/api/auth/google", "{\"idToken\":\"" + token + "\"}");

        assertThat(google.getStatus()).isEqualTo(200);
        assertThat(body(google).at("/user/id").asLong()).isEqualTo(id);
        assertThat(body(google).at("/user/name").asText()).isEqualTo("Ada Lovelace");
    }

    @Test
    void refreshRotatesAndReuseRevokesTheFamily() throws Exception {
        Cookie first = signIn(email()).getCookie("algologs_rt");

        MockHttpServletResponse rotated = refresh(first);
        assertThat(rotated.getStatus()).isEqualTo(200);
        Cookie second = rotated.getCookie("algologs_rt");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        assertThat(refresh(first).getStatus()).isEqualTo(401); // replayed
        assertThat(refresh(second).getStatus()).isEqualTo(401); // so the whole family is gone
    }

    @Test
    void parallelRefreshesCannotBothSucceed() throws Exception {
        Cookie cookie = signIn(email()).getCookie("algologs_rt");
        List<CompletableFuture<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return refresh(cookie).getStatus();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        assertThat(calls.stream().map(CompletableFuture::join)).containsExactlyInAnyOrder(200, 401);
    }

    @Test
    void logoutRevokesTheSession() throws Exception {
        Cookie cookie = signIn(email()).getCookie("algologs_rt");

        MockHttpServletResponse out = send(post("/api/auth/logout")
                .header("X-Requested-With", "algologs")
                .header("Origin", ORIGIN)
                .cookie(cookie));

        assertThat(out.getStatus()).isEqualTo(204);
        assertThat(out.getCookie("algologs_rt").getMaxAge()).isZero();
        assertThat(refresh(cookie).getStatus()).isEqualTo(401);
    }

    @Test
    void cookieEndpointsRejectCrossSiteRequests() throws Exception {
        Cookie cookie = signIn(email()).getCookie("algologs_rt");
        for (String path : new String[] {"/api/auth/refresh", "/api/auth/logout"}) {
            assertThat(send(post(path).header("Origin", ORIGIN).cookie(cookie)).getStatus()).isEqualTo(403);
            assertThat(send(post(path).header("X-Requested-With", "algologs").cookie(cookie)).getStatus())
                    .isEqualTo(403);
            assertThat(send(post(path)
                    .header("X-Requested-With", "algologs")
                    .header("Origin", "https://evil.example")
                    .cookie(cookie)).getStatus()).isEqualTo(403);
        }
        assertThat(refresh(cookie).getStatus()).isEqualTo(200); // none of those spent the token
    }

    @Test
    void badAccessTokensAre401() throws Exception {
        String token = body(signIn(email())).get("accessToken").asText();
        String[] parts = token.split("\\.");
        Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();

        String claims = new String(Base64.getUrlDecoder().decode(parts[1]));
        String tampered = parts[0] + "." + base64.encodeToString(claims.replace("\"sub\":\"", "\"sub\":\"9").getBytes())
                + "." + parts[2];
        String unsigned = base64.encodeToString("{\"alg\":\"none\"}".getBytes()) + "." + parts[1] + ".";
        Instant past = Instant.now().minusSeconds(3600);
        String expired = encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                        .issuer(SecurityConfig.ISSUER)
                        .subject("1")
                        .issuedAt(past)
                        .expiresAt(past.plusSeconds(900))
                        .build())).getTokenValue();

        for (String bad : new String[] {tampered, unsigned, expired}) {
            assertThat(meStatus(bad)).isEqualTo(401);
            // Also on public endpoints, so the client knows to refresh.
            assertThat(send(get("/api/health").header("Authorization", "Bearer " + bad)).getStatus()).isEqualTo(401);
        }
        assertThat(send(get("/api/me")).getStatus()).isEqualTo(401);
    }
}
