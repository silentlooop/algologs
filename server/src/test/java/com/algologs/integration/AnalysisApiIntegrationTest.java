package com.algologs.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.dto.ErrorResponse;
import com.algologs.dto.HealthResponse;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.repository.AnalysisRepository;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** POST → Postgres + Redis → GET, result cache, rate limit, 404, health, CORS — end to end. */
@IntegrationTest
class AnalysisApiIntegrationTest {

    /** Each test uses its own client IP (via X-Forwarded-For) so the per-IP rate limit doesn't leak between tests. */
    static final AtomicInteger IP = new AtomicInteger(1);

    @Autowired
    TestRestTemplate rest;

    @Autowired
    AnalysisRepository analyses;

    @Autowired
    JdbcTemplate jdbc;

    static String freshIp() {
        return "198.51.100." + IP.getAndIncrement();
    }

    static String uniqueCode() {
        return "public class C {\n    // " + UUID.randomUUID() + "\n    public static void solve(int[] a) { }\n}";
    }

    ResponseEntity<String> postRaw(AnalyzeRequest body, String ip) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Forwarded-For", ip);
        return rest.exchange("/api/analyses", HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    ResponseEntity<AnalyzeResponse> post(AnalyzeRequest body, String ip) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Forwarded-For", ip);
        return rest.exchange("/api/analyses", HttpMethod.POST, new HttpEntity<>(body, headers), AnalyzeResponse.class);
    }

    @Test
    void submitPersistsQueuedJobWithHintAndIpAndGetReturnsIt() {
        String ip = freshIp();
        String code = uniqueCode();
        ResponseEntity<AnalyzeResponse> response = post(new AnalyzeRequest(code, "Sorting"), ip);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        AnalyzeResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(body.topic()).isEqualTo("/topic/analyses/" + body.publicId());

        Analysis row = analyses.findByPublicId(body.publicId()).orElseThrow();
        assertThat(row.getCode()).isEqualTo(code);
        assertThat(row.getClientIp()).isEqualTo(ip);
        assertThat(row.getAlgorithmTypeHint()).isEqualTo("Sorting");
        assertThat(row.getCodeHash()).hasSize(64);

        ResponseEntity<AnalysisResultDto> get =
                rest.getForEntity("/api/analyses/" + body.publicId(), AnalysisResultDto.class);
        assertThat(get.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get.getBody().publicId()).isEqualTo(body.publicId());
        assertThat(get.getBody().createdAt()).isNotNull();
    }

    @Test
    void doneResultIsReusedForSameCodeModuloWhitespaceWithin7Days() {
        String code = uniqueCode();
        UUID first = post(new AnalyzeRequest(code, null), freshIp()).getBody().publicId();

        // Not DONE yet: a resubmission is a new job.
        UUID second = post(new AnalyzeRequest(code, null), freshIp()).getBody().publicId();
        assertThat(second).isNotEqualTo(first);

        jdbc.update("update analysis set status = 'DONE' where public_id = ?", first);

        String reformatted = "  " + code.replace("\n", "\r\n\t  ") + "\n\n";
        ResponseEntity<AnalyzeResponse> hit = post(new AnalyzeRequest(reformatted, "Searching"), freshIp());
        assertThat(hit.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(hit.getBody().publicId()).isEqualTo(first);
        assertThat(hit.getBody().status()).isEqualTo(AnalysisStatus.DONE);
        assertThat(hit.getBody().topic()).isEqualTo("/topic/analyses/" + first);

        // Older than the 7-day TTL: re-run.
        jdbc.update("update analysis set created_at = now() - interval '8 days' where public_id = ?", first);
        ResponseEntity<AnalyzeResponse> stale = post(new AnalyzeRequest(code, null), freshIp());
        assertThat(stale.getBody().publicId()).isNotEqualTo(first);
        assertThat(stale.getBody().status()).isEqualTo(AnalysisStatus.QUEUED);
    }

    @Test
    void fourthAnonymousSubmissionInAMinuteIs429() {
        String ip = freshIp();
        String client = "algologs_cid=" + UUID.randomUUID();
        HttpHeaders sameClient = headers(ip);
        sameClient.add(HttpHeaders.COOKIE, client);
        for (int i = 0; i < 3; i++) {
            assertThat(rest.exchange("/api/analyses", HttpMethod.POST,
                            new HttpEntity<>(new AnalyzeRequest(uniqueCode(), null), sameClient), String.class)
                    .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        }
        ResponseEntity<ErrorResponse> limited = rest.exchange(
                "/api/analyses", HttpMethod.POST, new HttpEntity<>(new AnalyzeRequest(uniqueCode(), null), sameClient),
                ErrorResponse.class);
        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getHeaders().getFirst("Retry-After")).isNotBlank();
        assertThat(limited.getBody().message()).contains("Rate limit");

        // A client without the cookie is a new one.
        assertThat(post(new AnalyzeRequest(uniqueCode(), null), freshIp()).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
    }

    @Test
    void validationErrorIs400() {
        ResponseEntity<String> response = postRaw(new AnalyzeRequest("", null), freshIp());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("VALIDATION_FAILED");
    }

    @Test
    void unknownIdIs404() {
        ResponseEntity<ErrorResponse> response = rest.getForEntity("/api/analyses/" + UUID.randomUUID(), ErrorResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().status()).isEqualTo(404);
    }

    @Test
    void healthReportsRealQueueLength() {
        HealthResponse health = rest.getForObject("/api/health", HealthResponse.class);
        assertThat(health.status()).isEqualTo("UP");
        assertThat(health.queueLength()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void sockJsInfoEndpointAllowsConfiguredOrigin() {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin("https://algologs-client.vercel.app");
        ResponseEntity<String> info = rest.exchange("/ws/info", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(info.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(info.getHeaders().getAccessControlAllowOrigin()).isEqualTo("https://algologs-client.vercel.app");

        headers.setOrigin("https://evil.example");
        ResponseEntity<String> denied = rest.exchange("/ws/info", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private static HttpHeaders headers(String ip) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-Forwarded-For", ip);
        return headers;
    }
}
