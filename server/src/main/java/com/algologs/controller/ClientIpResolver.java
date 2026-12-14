package com.algologs.controller;

import com.algologs.config.AnalysisProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Resolves the real client IP behind reverse proxies (Railway's edge) for rate limiting and {@code client_ip}.
 *
 * <p>Each proxy appends the address it received the request from to {@code X-Forwarded-For}, so only the
 * rightmost {@code trustedProxyHops} entries are trustworthy; anything further left can be forged by the client.
 * With N trusted hops the client IP is the N-th entry from the right. Without the header (or with 0 hops) the
 * socket address is used.
 */
@Component
public class ClientIpResolver {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";
    private static final int MAX_LENGTH = 45; // analysis.client_ip VARCHAR(45)

    private final int trustedProxyHops;

    public ClientIpResolver(AnalysisProperties properties) {
        this.trustedProxyHops = properties.rateLimit().trustedProxyHops();
    }

    public String resolve(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        if (trustedProxyHops > 0) {
            List<String> forwarded = new ArrayList<>();
            for (String header : Collections.list(request.getHeaders(X_FORWARDED_FOR))) {
                for (String part : header.split(",")) {
                    if (!part.isBlank()) {
                        forwarded.add(part.trim());
                    }
                }
            }
            if (!forwarded.isEmpty()) {
                ip = forwarded.get(Math.max(0, forwarded.size() - trustedProxyHops));
            }
        }
        if (ip == null || ip.isBlank()) {
            return "unknown";
        }
        return ip.length() > MAX_LENGTH ? ip.substring(0, MAX_LENGTH) : ip;
    }
}
