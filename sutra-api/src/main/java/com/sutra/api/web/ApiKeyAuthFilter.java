package com.sutra.api.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Optional constant-time API key filter protecting {@code /api/**} control-plane endpoints when enabled.
 */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-Sutra-Api-Key";
    private static final String BEARER_PREFIX = "Bearer ";

    private final boolean enabled;
    private final byte[] expectedKeyBytes;

    public ApiKeyAuthFilter(
            @Value("${sutra.security.enabled:false}") boolean enabled,
            @Value("${sutra.security.api-key:}") String apiKey
    ) {
        this.enabled = enabled;
        String normalized = apiKey != null ? apiKey.trim() : "";
        if (enabled && normalized.isEmpty()) {
            throw new IllegalStateException("sutra.security.api-key must not be blank when sutra.security.enabled=true");
        }
        this.expectedKeyBytes = normalized.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String presented = extractPresentedKey(request);
        if (presented != null && MessageDigest.isEqual(
                expectedKeyBytes,
                presented.getBytes(StandardCharsets.UTF_8)
        )) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
                {"type":"urn:sutra:problem:unauthorized","title":"Unauthorized","status":401,"detail":"Missing or invalid X-Sutra-Api-Key header"}
                """.trim());
    }

    private static String extractPresentedKey(HttpServletRequest request) {
        String direct = request.getHeader(API_KEY_HEADER);
        if (direct != null && !direct.isBlank()) {
            return direct.trim();
        }
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }
}
