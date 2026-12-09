package com.sutra.api.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Extracts or mints multi-tenant ({@code X-Sutra-Tenant-Id}) and W3C distributed tracing ({@code traceparent})
 * metadata for every control-plane request, binding both into SLF4J {@link MDC}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class TenantAndTraceFilter extends OncePerRequestFilter {

    public static final String TENANT_HEADER = "X-Sutra-Tenant-Id";
    public static final String TRACEPARENT_HEADER = "traceparent";

    private static final Pattern VALID_TENANT = Pattern.compile("^[a-zA-Z0-9._-]{1,120}$");
    private static final Pattern VALID_TRACEPARENT = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String tenantId = resolveTenantId(request);
        String traceparent = resolveTraceparent(request);
        String[] parts = traceparent.split("-");
        String traceId = parts[1];
        String spanId = parts[2];

        TenantAndTraceContext.set(tenantId, traceparent);
        MDC.put("tenantId", tenantId);
        MDC.put("traceparent", traceparent);
        MDC.put("traceId", traceId);
        MDC.put("spanId", spanId);
        response.setHeader(TENANT_HEADER, tenantId);
        response.setHeader(TRACEPARENT_HEADER, traceparent);

        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantAndTraceContext.clear();
            MDC.remove("tenantId");
            MDC.remove("traceparent");
            MDC.remove("traceId");
            MDC.remove("spanId");
        }
    }

    private static String resolveTenantId(HttpServletRequest request) {
        String raw = request.getHeader(TENANT_HEADER);
        if (raw != null) {
            String trimmed = raw.trim();
            if (VALID_TENANT.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return TenantAndTraceContext.DEFAULT_TENANT;
    }

    private static String resolveTraceparent(HttpServletRequest request) {
        String raw = request.getHeader(TRACEPARENT_HEADER);
        if (raw != null) {
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            if (VALID_TRACEPARENT.matcher(normalized).matches()
                    && !normalized.contains("-00000000000000000000000000000000-")
                    && !normalized.contains("-0000000000000000-")) {
                return normalized;
            }
        }
        byte[] traceBytes = new byte[16];
        byte[] spanBytes = new byte[8];
        RANDOM.nextBytes(traceBytes);
        RANDOM.nextBytes(spanBytes);
        return "00-" + HEX.formatHex(traceBytes) + "-" + HEX.formatHex(spanBytes) + "-01";
    }
}
