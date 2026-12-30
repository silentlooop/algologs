package com.algologs.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.entity.AnalysisStatus;
import com.algologs.exception.AnalysisNotFoundException;
import com.algologs.exception.QueueFullException;
import com.algologs.exception.RateLimitExceededException;
import com.algologs.service.AnalysisService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AnalysisController.class)
@AutoConfigureMockMvc(addFilters = false) // security is covered by AuthIntegrationTest
@Import(ClientIpResolver.class)
class AnalysisControllerTest {

    static final String CODE = "public class A { public static void solve(int[] a) {} }";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper json;

    @MockitoBean
    AnalysisService service;

    private ResultActions postBody(Object body) throws Exception {
        return mvc.perform(post("/api/analyses")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    @Test
    void submitReturns202WithJobIdStatusAndTopic() throws Exception {
        when(service.submit(any(), anyString())).thenReturn(AnalyzeResponse.of(17, AnalysisStatus.QUEUED));

        postBody(new AnalyzeRequest(CODE, "Sorting"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/analyses/17"))
                .andExpect(jsonPath("$.jobId").value(17))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.topic").value("/topic/analyses/17"));

        verify(service).submit(eq(new AnalyzeRequest(CODE, "Sorting")), eq("127.0.0.1"));
    }

    @Test
    void submitAcceptsNullHint() throws Exception {
        when(service.submit(any(), anyString())).thenReturn(AnalyzeResponse.of(1, AnalysisStatus.QUEUED));
        mvc.perform(post("/api/analyses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"class X{}\",\"algorithmTypeHint\":null}"))
                .andExpect(status().isAccepted());
    }

    @Test
    void submitUsesForwardedClientIp() throws Exception {
        when(service.submit(any(), anyString())).thenReturn(AnalyzeResponse.of(1, AnalysisStatus.QUEUED));
        mvc.perform(post("/api/analyses")
                        .header("X-Forwarded-For", "6.6.6.6, 203.0.113.9")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new AnalyzeRequest(CODE, null))))
                .andExpect(status().isAccepted());
        verify(service).submit(any(), eq("203.0.113.9"));
    }

    @Test
    void blankCodeIs400WithFieldError() throws Exception {
        postBody(new AnalyzeRequest("   ", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors.code").value("code must not be empty"))
                .andExpect(jsonPath("$.message").value("code must not be empty"));
        verify(service, never()).submit(any(), anyString());
    }

    @Test
    void missingCodeIs400() throws Exception {
        postBody(Map.of("algorithmTypeHint", "Sorting"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.code").exists());
    }

    @Test
    void codeOver20KbIs400() throws Exception {
        postBody(new AnalyzeRequest("x".repeat(20 * 1024 + 1), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.code").value("code must be at most 20480 bytes"));
        verify(service, never()).submit(any(), anyString());
    }

    @Test
    void codeOfExactly20KbIsAccepted() throws Exception {
        when(service.submit(any(), anyString())).thenReturn(AnalyzeResponse.of(1, AnalysisStatus.QUEUED));
        postBody(new AnalyzeRequest("x".repeat(20 * 1024), null)).andExpect(status().isAccepted());
    }

    @Test
    void multiByteCodeIsMeasuredInBytes() throws Exception {
        // 7,000 chars × 3 bytes ("€") = 21,000 bytes > 20,480
        postBody(new AnalyzeRequest("€".repeat(7_000), null)).andExpect(status().isBadRequest());
    }

    @Test
    void overlongHintIs400() throws Exception {
        postBody(new AnalyzeRequest(CODE, "h".repeat(51)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.algorithmTypeHint").exists());
    }

    @Test
    void malformedJsonIs400() throws Exception {
        mvc.perform(post("/api/analyses").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST"));
    }

    @Test
    void rateLimitedIs429WithRetryAfter() throws Exception {
        when(service.submit(any(), anyString()))
                .thenThrow(new RateLimitExceededException("Rate limit exceeded: slow down.", 42));
        postBody(new AnalyzeRequest(CODE, null))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value("Rate limit exceeded: slow down."));
    }

    @Test
    void queueFullIs503() throws Exception {
        when(service.submit(any(), anyString())).thenThrow(new QueueFullException(200));
        postBody(new AnalyzeRequest(CODE, null))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("QUEUE_FULL"))
                .andExpect(jsonPath("$.message", containsString("queue is full")));
    }

    @Test
    void getReturnsResultDto() throws Exception {
        when(service.getResult(17)).thenReturn(new AnalysisResultDto(
                17L, AnalysisStatus.RUNNING, null, null, null, null, null, null, null, null, false, false, null,
                List.of(), null, null, List.of(), List.of(), Instant.parse("2026-12-14T10:00:00Z"), null));

        mvc.perform(get("/api/analyses/17"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(17))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-14T10:00:00Z"))
                .andExpect(jsonPath("$.timeCurve").isArray());
    }

    @Test
    void getUnknownIdIs404() throws Exception {
        when(service.getResult(99)).thenThrow(new AnalysisNotFoundException(99));
        mvc.perform(get("/api/analyses/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value("Analysis 99 not found."));
    }

    @Test
    void getNonNumericIdIs400() throws Exception {
        mvc.perform(get("/api/analyses/abc")).andExpect(status().isBadRequest());
    }

    @Test
    void wrongMethodIs405() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/analyses/1"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.status").value(405));
    }

    @Test
    void corsPreflightAllowsVercelOriginOnly() throws Exception {
        mvc.perform(options("/api/analyses")
                        .header("Origin", "https://algologs-client.vercel.app")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://algologs-client.vercel.app"));

        mvc.perform(options("/api/analyses")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }
}
