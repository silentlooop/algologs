package com.algologs.controller;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.service.AnalysisService;
import com.algologs.service.AnalysisService.Caller;
import com.algologs.service.AnalysisService.Submission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Submit an analysis and read its result. HTTP only; logic lives in {@link AnalysisService}. */
@RestController
@RequestMapping("/api/analyses")
public class AnalysisController {

    static final String CLIENT_COOKIE = "algologs_cid";
    private static final Pattern UUID_FORMAT = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private final AnalysisService analysisService;
    private final ClientIpResolver clientIpResolver;

    public AnalysisController(AnalysisService analysisService, ClientIpResolver clientIpResolver) {
        this.analysisService = analysisService;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * {@code 202 {publicId, status, topic}}; subscribe to {@code topic} and/or poll the result. Signing in is
     * optional; anonymous callers get a client-id cookie that their rate limit is keyed on.
     */
    @PostMapping
    public ResponseEntity<AnalyzeResponse> submit(
            @Valid @RequestBody AnalyzeRequest request,
            @AuthenticationPrincipal Jwt jwt,
            @CookieValue(name = CLIENT_COOKIE, required = false) String clientId,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        Long userId = jwt == null ? null : Long.valueOf(jwt.getSubject());
        Caller caller = new Caller(
                userId,
                userId == null ? clientId(clientId, httpResponse) : null,
                clientIpResolver.resolve(httpRequest));
        Submission submission = analysisService.submit(request, caller);
        AnalyzeResponse response = submission.response();
        ResponseEntity.BodyBuilder builder = ResponseEntity.accepted()
                .location(URI.create("/api/analyses/" + response.publicId()));
        if (submission.remaining() >= 0) {
            builder.header("X-RateLimit-Remaining", Long.toString(submission.remaining()));
        }
        return builder.body(response);
    }

    /** The full result in any status (polling fallback). */
    @GetMapping("/{publicId}")
    public AnalysisResultDto get(@PathVariable UUID publicId) {
        return analysisService.getResult(publicId);
    }

    /** The caller's existing client id if it is one we could have issued, else a new one in a cookie. */
    private static String clientId(String cookie, HttpServletResponse response) {
        if (cookie != null && UUID_FORMAT.matcher(cookie).matches()) {
            return cookie;
        }
        String id = UUID.randomUUID().toString();
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(CLIENT_COOKIE, id)
                .httpOnly(true)
                .secure(true)
                .sameSite("None")
                .path("/api")
                .maxAge(Duration.ofDays(365))
                .build()
                .toString());
        return id;
    }
}
