package com.sutra.api.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded token-bucket HTTP rate limiter per {@code (tenantId, remoteAddr)} protecting control-plane APIs
 * against burst saturation and brute-force attacks.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final int MAX_TRACKED_BUCKETS = 4096;

    private final boolean enabled;
    private final double capacity;
    private final double refillPerSecond;
    private final NanoClock nanoClock;
    private final Map<String, TokenBucket> buckets;

    @Autowired
    public RateLimitFilter(
            @Value("${sutra.security.rate-limit.enabled:true}") boolean enabled,
            @Value("${sutra.security.rate-limit.capacity:200}") int capacity,
            @Value("${sutra.security.rate-limit.refill-per-second:50}") int refillPerSecond
    ) {
        this(enabled, capacity, refillPerSecond, System::nanoTime);
    }

    RateLimitFilter(boolean enabled, int capacity, int refillPerSecond, NanoClock nanoClock) {
        this.enabled = enabled;
        this.capacity = Math.max(1, capacity);
        this.refillPerSecond = Math.max(1, refillPerSecond);
        this.nanoClock = nanoClock != null ? nanoClock : System::nanoTime;
        this.buckets = Collections.synchronizedMap(new LinkedHashMap<>(128, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, TokenBucket> eldest) {
                return size() > MAX_TRACKED_BUCKETS;
            }
        });
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        String path = request.getRequestURI();
        return path == null || (!path.startsWith("/api/") && !path.startsWith("/api/v1/"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String key = TenantAndTraceContext.currentTenantId() + "|"
                + (request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown");
        TokenBucket bucket = buckets.computeIfAbsent(key, ignored -> new TokenBucket(capacity, nanoClock.nanoTime()));
        long nowNanos = nanoClock.nanoTime();

        TokenBucket.AcquireResult result = bucket.tryConsume(capacity, refillPerSecond, nowNanos);
        response.setHeader("X-RateLimit-Limit", String.valueOf((long) capacity));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(result.remaining()));

        if (!result.allowed()) {
            log.warn("SECURITY_EVENT=RATE_LIMITED bucketKey={} uri={} method={}",
                    key, request.getRequestURI(), request.getMethod());
            response.setStatus(429);
            response.setHeader("Retry-After", "1");
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write("""
                    {"type":"urn:sutra:problem:rate-limited","title":"Too Many Requests","status":429,"detail":"Rate limit exceeded for tenant or client address"}
                    """.trim());
            return;
        }

        filterChain.doFilter(request, response);
    }

    @FunctionalInterface
    interface NanoClock {
        long nanoTime();
    }

    private static final class TokenBucket {
        private double tokens;
        private long lastRefillNanos;

        TokenBucket(double initialTokens, long nowNanos) {
            this.tokens = initialTokens;
            this.lastRefillNanos = nowNanos;
        }

        synchronized AcquireResult tryConsume(double maxTokens, double refillPerSec, long nowNanos) {
            long elapsedNanos = Math.max(0L, nowNanos - lastRefillNanos);
            if (elapsedNanos > 0L) {
                double added = (elapsedNanos / 1_000_000_000.0) * refillPerSec;
                tokens = Math.min(maxTokens, tokens + added);
                lastRefillNanos = nowNanos;
            }
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return new AcquireResult(true, Math.max(0L, (long) Math.floor(tokens)));
            }
            return new AcquireResult(false, 0L);
        }

        record AcquireResult(boolean allowed, long remaining) {
        }
    }
}
