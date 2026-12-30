package com.algologs.auth;

import com.algologs.exception.RateLimitExceededException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

/**
 * Emailed 6-digit codes, stored hashed in Redis: single use, 10 minutes, at most 5 wrong attempts. Requests
 * are limited per email (one a minute, 5 an hour) and per IP (20 an hour). Unlike analysis rate limiting
 * this fails closed: without Redis there is no sign-in.
 */
@Service
public class OtpService {

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration COOLDOWN = Duration.ofSeconds(60);
    static final Duration WINDOW = Duration.ofHours(1);
    static final int PER_EMAIL = 5;
    static final int PER_IP = 20;
    static final int MAX_ATTEMPTS = 5;

    /** Counts an attempt and returns the stored hash, only if the code still exists. */
    private static final RedisScript<List> ATTEMPT = new DefaultRedisScript<>("""
            if redis.call('exists', KEYS[1]) == 0 then return {} end
            local attempts = redis.call('hincrby', KEYS[1], 'attempts', 1)
            return {redis.call('hget', KEYS[1], 'hash'), tostring(attempts)}
            """, List.class);

    /** INCR that starts the window on the first hit. */
    private static final RedisScript<Long> COUNT = new DefaultRedisScript<>("""
            local n = redis.call('incr', KEYS[1])
            if n == 1 then redis.call('expire', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;
    private final EmailSender sender;

    public OtpService(StringRedisTemplate redis, EmailSender sender) {
        this.redis = redis;
        this.sender = sender;
    }

    /** Emails a new code, replacing any earlier one. {@code email} must already be lowercased. */
    public void request(String email, String clientIp) {
        count("otp:ip:" + clientIp, PER_IP);
        String cooldown = "otp:cooldown:" + email;
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(cooldown, "1", COOLDOWN))) {
            throw limited("Please wait before requesting another code.", cooldown);
        }
        count("otp:email:" + email, PER_EMAIL);

        String code = "%06d".formatted(Tokens.RANDOM.nextInt(1_000_000));
        String key = key(email);
        redis.delete(key);
        redis.opsForHash().putAll(key, Map.of("hash", Tokens.sha256(code + email), "attempts", "0"));
        redis.expire(key, CODE_TTL);
        sender.sendSignInCode(email, code);
    }

    /** Consumes the code, or throws {@code OTP_EXPIRED}, {@code OTP_INVALID} or {@code OTP_TOO_MANY_ATTEMPTS}. */
    public void verify(String email, String code) {
        String key = key(email);
        List<?> stored = redis.execute(ATTEMPT, List.of(key));
        if (stored == null || stored.isEmpty()) {
            throw expired();
        }
        int attempts = Integer.parseInt((String) stored.get(1));
        boolean matches = attempts <= MAX_ATTEMPTS && MessageDigest.isEqual(
                ((String) stored.get(0)).getBytes(StandardCharsets.US_ASCII),
                Tokens.sha256(code + email).getBytes(StandardCharsets.US_ASCII));
        if (matches) {
            // Only the request that removes the key may sign in.
            if (!Boolean.TRUE.equals(redis.delete(key))) {
                throw expired();
            }
            return;
        }
        if (attempts >= MAX_ATTEMPTS) {
            redis.delete(key);
            throw new AuthException(400, "OTP_TOO_MANY_ATTEMPTS", "Too many wrong codes. Request a new one.", 0);
        }
        throw new AuthException(400, "OTP_INVALID", "That code is not right.", MAX_ATTEMPTS - attempts);
    }

    private void count(String key, int limit) {
        Long n = redis.execute(COUNT, List.of(key), Long.toString(WINDOW.toSeconds()));
        if (n != null && n > limit) {
            throw limited("Too many codes requested. Try again later.", key);
        }
    }

    private RateLimitExceededException limited(String message, String key) {
        Long seconds = redis.getExpire(key, TimeUnit.SECONDS);
        return new RateLimitExceededException(message, Math.max(1, seconds == null ? 1 : seconds));
    }

    private static String key(String email) {
        return "otp:" + email;
    }

    private static AuthException expired() {
        return new AuthException(400, "OTP_EXPIRED", "That code has expired. Request a new one.");
    }
}
