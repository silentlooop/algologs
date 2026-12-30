package com.algologs.controller;

import com.algologs.auth.AccountService;
import com.algologs.auth.AuthException;
import com.algologs.auth.OtpService;
import com.algologs.auth.SessionService;
import com.algologs.auth.SessionService.Session;
import com.algologs.config.AnalysisProperties;
import com.algologs.dto.UserDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfiguration;

/**
 * Sign-in, refresh and logout. The refresh token travels only in an HttpOnly cookie scoped to this path;
 * it is {@code SameSite=None} because the frontend and API are on different sites, so refresh and logout
 * also require a custom header and an allowed {@code Origin}.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    static final String COOKIE = "algologs_rt";
    static final String CSRF_HEADER_VALUE = "algologs";

    record OtpRequest(@NotBlank @Email @Size(max = 255) String email) {}

    record OtpVerify(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code.") String code) {}

    record GoogleLogin(@NotBlank @Size(max = 4096) String idToken) {}

    record AuthResponse(String accessToken, long expiresIn, UserDto user) {}

    private final OtpService otp;
    private final AccountService accounts;
    private final SessionService sessions;
    private final ClientIpResolver clientIps;
    private final CorsConfiguration origins = new CorsConfiguration();

    public AuthController(OtpService otp, AccountService accounts, SessionService sessions,
            ClientIpResolver clientIps, AnalysisProperties properties) {
        this.otp = otp;
        this.accounts = accounts;
        this.sessions = sessions;
        this.clientIps = clientIps;
        this.origins.setAllowedOriginPatterns(properties.cors().allowedOrigins());
    }

    /** Always 202 with no body, so it can't be used to find out which emails have accounts. */
    @PostMapping("/otp/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestCode(@Valid @RequestBody OtpRequest body, HttpServletRequest request) {
        otp.request(normalize(body.email()), clientIps.resolve(request));
    }

    @PostMapping("/otp/verify")
    public AuthResponse verifyCode(@Valid @RequestBody OtpVerify body, HttpServletResponse response) {
        String email = normalize(body.email());
        otp.verify(email, body.code());
        return signedIn(sessions.start(accounts.forEmail(email)), response);
    }

    @PostMapping("/google")
    public AuthResponse google(@Valid @RequestBody GoogleLogin body, HttpServletResponse response) {
        return signedIn(sessions.start(accounts.forGoogle(body.idToken())), response);
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(
            @CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin,
            HttpServletResponse response) {
        checkCsrf(requestedWith, origin);
        try {
            if (token == null) {
                throw new AuthException(401, "SESSION_EXPIRED", "You are not signed in.");
            }
            return signedIn(sessions.refresh(token), response);
        } catch (AuthException e) {
            setCookie(response, "", Duration.ZERO);
            throw e;
        }
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @CookieValue(name = COOKIE, required = false) String token,
            @RequestHeader(name = "X-Requested-With", required = false) String requestedWith,
            @RequestHeader(name = HttpHeaders.ORIGIN, required = false) String origin,
            HttpServletResponse response) {
        checkCsrf(requestedWith, origin);
        if (token != null) {
            sessions.revoke(token);
        }
        setCookie(response, "", Duration.ZERO);
    }

    private void checkCsrf(String requestedWith, String origin) {
        if (!CSRF_HEADER_VALUE.equals(requestedWith) || origin == null || origins.checkOrigin(origin) == null) {
            throw new AuthException(403, "FORBIDDEN", "Cross-site request blocked.");
        }
    }

    private AuthResponse signedIn(Session session, HttpServletResponse response) {
        setCookie(response, session.refreshToken(), SessionService.REFRESH_TTL);
        return new AuthResponse(
                session.accessToken(), SessionService.ACCESS_TTL.toSeconds(), UserDto.of(session.user()));
    }

    private static void setCookie(HttpServletResponse response, String value, Duration maxAge) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("None")
                .path("/api/auth")
                .maxAge(maxAge)
                .build()
                .toString());
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
