package com.algologs.auth;

import com.algologs.config.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues, rotates and revokes sessions: a short-lived access JWT plus a rotating refresh token. */
@Service
public class SessionService {

    public static final Duration ACCESS_TTL = Duration.ofMinutes(15);
    public static final Duration REFRESH_TTL = Duration.ofDays(30);
    private static final Duration KEEP_EXPIRED = Duration.ofDays(7);

    /** A signed-in session; {@code refreshToken} is the raw value for the cookie. */
    public record Session(String accessToken, String refreshToken, User user) {}

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final JwtEncoder encoder;

    public SessionService(UserRepository users, RefreshTokenRepository refreshTokens, JwtEncoder encoder) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.encoder = encoder;
    }

    /** A new session (new token family) after a successful login. */
    @Transactional
    public Session start(User user) {
        user.setLastLoginAt(Instant.now());
        users.save(user);
        String raw = Tokens.random();
        save(user.getId(), UUID.randomUUID(), raw);
        return new Session(accessToken(user), raw, user);
    }

    /**
     * Swaps a refresh token for a new one. A token that was already rotated or revoked means it was copied,
     * so its whole family is revoked. {@code noRollbackFor} keeps that revocation when we then throw.
     */
    @Transactional(noRollbackFor = AuthException.class)
    public Session refresh(String raw) {
        RefreshToken current = refreshTokens.lockByTokenHash(Tokens.sha256(raw)).orElseThrow(SessionService::expired);
        Instant now = Instant.now();
        if (current.getRevokedAt() != null) {
            refreshTokens.revokeFamily(current.getFamilyId(), now);
            throw expired();
        }
        if (current.getExpiresAt().isBefore(now)) {
            throw expired();
        }
        User user = users.findById(current.getUserId()).orElseThrow(SessionService::expired);
        String next = Tokens.random();
        current.rotateTo(save(user.getId(), current.getFamilyId(), next), now);
        return new Session(accessToken(user), next, user);
    }

    /** Logout: revokes every token of the session this one belongs to. Unknown tokens are ignored. */
    @Transactional
    public void revoke(String raw) {
        refreshTokens.lockByTokenHash(Tokens.sha256(raw))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), Instant.now()));
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void deleteOldTokens() {
        refreshTokens.deleteExpiredBefore(Instant.now().minus(KEEP_EXPIRED));
    }

    private RefreshToken save(Long userId, UUID familyId, String raw) {
        return refreshTokens.save(
                new RefreshToken(userId, familyId, Tokens.sha256(raw), Instant.now().plus(REFRESH_TTL)));
    }

    private String accessToken(User user) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(SecurityConfig.ISSUER)
                .subject(Long.toString(user.getId()))
                .claim("email", user.getEmail())
                .issuedAt(now)
                .expiresAt(now.plus(ACCESS_TTL))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static AuthException expired() {
        return new AuthException(401, "SESSION_EXPIRED", "Your session has ended. Please sign in again.");
    }
}
