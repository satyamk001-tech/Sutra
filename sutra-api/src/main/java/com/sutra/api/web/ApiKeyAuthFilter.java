package com.sutra.api.web;

import com.sutra.api.auth.JwtTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Control-plane authentication and RBAC filter supporting constant-time API keys with
 * server-configured role assignment, HS256 OIDC JWT verification (including rotated keys),
 * Spring {@link SecurityContextHolder} binding, role enforcement ({@code ADMIN}, {@code OPERATOR},
 * {@code VIEWER}), and protection of `/api/**`, `/api/v1/**`, `/actuator/prometheus`, `/v3/api-docs/**`,
 * and `/swagger-ui/**`.
 */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthFilter.class);
    public static final String API_KEY_HEADER = "X-Sutra-Api-Key";
    private static final String BEARER_PREFIX = "Bearer ";

    private final boolean enabled;
    private final byte[] expectedKeyBytes;
    private final String configuredApiKeyRole;
    private final boolean rbacEnabled;
    private final JwtTokenService jwtTokenService;

    public ApiKeyAuthFilter(boolean enabled, String apiKey) {
        this(enabled, apiKey, false, "ADMIN", "", "", JsonMapper.builder().build());
    }

    public ApiKeyAuthFilter(
            boolean enabled,
            String apiKey,
            boolean rbacEnabled,
            String oidcHmacSecret,
            String expectedIssuer,
            JsonMapper jsonMapper
    ) {
        this(enabled, apiKey, rbacEnabled, "ADMIN", oidcHmacSecret, expectedIssuer, jsonMapper);
    }

    @Autowired
    public ApiKeyAuthFilter(
            @Value("${sutra.security.enabled:false}") boolean enabled,
            @Value("${sutra.security.api-key:}") String apiKey,
            @Value("${sutra.security.rbac-enabled:false}") boolean rbacEnabled,
            @Value("${sutra.security.api-key-role:ADMIN}") String apiKeyRole,
            @Value("${sutra.security.oidc.hmac-secret:}") String oidcHmacSecret,
            @Value("${sutra.security.oidc.issuer:https://sutra.local}") String expectedIssuer,
            ObjectProvider<JwtTokenService> jwtTokenServiceProvider,
            ObjectProvider<JsonMapper> jsonMapperProvider
    ) {
        this(
                enabled,
                apiKey,
                rbacEnabled,
                apiKeyRole,
                jwtTokenServiceProvider != null && jwtTokenServiceProvider.getIfAvailable() != null
                        ? jwtTokenServiceProvider.getIfAvailable()
                        : new JwtTokenService(
                                oidcHmacSecret,
                                "",
                                expectedIssuer,
                                Duration.ofMinutes(15),
                                jsonMapperProvider != null
                                        ? jsonMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                                        : JsonMapper.builder().build(),
                                Clock.systemUTC()
                        )
        );
    }

    public ApiKeyAuthFilter(
            boolean enabled,
            String apiKey,
            boolean rbacEnabled,
            String apiKeyRole,
            String oidcHmacSecret,
            String expectedIssuer,
            JsonMapper jsonMapper
    ) {
        this(
                enabled,
                apiKey,
                rbacEnabled,
                apiKeyRole,
                new JwtTokenService(
                        oidcHmacSecret,
                        "",
                        expectedIssuer,
                        Duration.ofMinutes(15),
                        jsonMapper,
                        Clock.systemUTC()
                )
        );
    }

    public ApiKeyAuthFilter(
            boolean enabled,
            String apiKey,
            boolean rbacEnabled,
            String apiKeyRole,
            JwtTokenService jwtTokenService
    ) {
        this.enabled = enabled;
        String normalizedKey = apiKey != null ? apiKey.trim() : "";
        this.jwtTokenService = jwtTokenService;
        if (enabled && normalizedKey.isEmpty() && (jwtTokenService == null || !jwtTokenService.isVerificationConfigured())) {
            throw new IllegalStateException(
                    "Configure sutra.security.api-key or sutra.security.oidc.hmac-secret when sutra.security.enabled=true");
        }
        this.expectedKeyBytes = normalizedKey.getBytes(StandardCharsets.UTF_8);
        this.rbacEnabled = rbacEnabled;
        this.configuredApiKeyRole = JwtTokenService.normalizeRole(apiKeyRole);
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
        if (path == null) {
            return true;
        }
        if (path.startsWith("/api/auth/") || path.startsWith("/api/v1/auth/")) {
            return true;
        }
        return !path.startsWith("/api/")
                && !path.startsWith("/actuator/prometheus")
                && !path.startsWith("/v3/api-docs")
                && !path.startsWith("/swagger-ui");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        AuthPrincipal principal = authenticate(request);
        if (principal == null) {
            log.warn("SECURITY_EVENT=AUTH_FAILED method={} uri={} correlationId={}",
                    request.getMethod(), request.getRequestURI(), MDC.get(CorrelationIdFilter.MDC_KEY));
            writeProblem(
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "urn:sutra:problem:unauthorized",
                    "Unauthorized",
                    "Missing or invalid authentication credentials"
            );
            return;
        }

        TenantAndTraceContext.setAuthenticatedRole(principal.role());
        if (principal.tenantId() != null) {
            TenantAndTraceContext.lockAuthenticatedTenant(principal.tenantId());
            MDC.put("tenantId", principal.tenantId());
            response.setHeader(TenantAndTraceFilter.TENANT_HEADER, principal.tenantId());
        }

        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                principal.subject(),
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + principal.role()))
        );
        SecurityContextHolder.getContext().setAuthentication(authentication);

        if ((rbacEnabled || isPrivilegedOpsEndpoint(request.getRequestURI()))
                && !isAuthorized(principal.role(), request.getMethod(), request.getRequestURI())) {
            log.warn("SECURITY_EVENT=RBAC_DENIED role={} method={} uri={} tenantId={}",
                    principal.role(), request.getMethod(), request.getRequestURI(),
                    TenantAndTraceContext.currentTenantId());
            writeProblem(
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    "urn:sutra:problem:forbidden",
                    "Forbidden",
                    "Role '" + principal.role() + "' is not permitted to invoke "
                            + request.getMethod() + " " + request.getRequestURI()
            );
            return;
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private AuthPrincipal authenticate(HttpServletRequest request) {
        String presentedKey = extractDirectOrBearer(request);
        if (presentedKey == null) {
            return null;
        }
        if (expectedKeyBytes.length > 0 && MessageDigest.isEqual(
                expectedKeyBytes,
                presentedKey.getBytes(StandardCharsets.UTF_8)
        )) {
            return new AuthPrincipal("api-key-client", configuredApiKeyRole, null);
        }
        if (jwtTokenService != null && presentedKey.chars().filter(c -> c == '.').count() == 2) {
            JwtTokenService.VerifiedJwtClaims claims = jwtTokenService.verifyAccessToken(presentedKey);
            if (claims != null) {
                return new AuthPrincipal(claims.subject(), claims.role(), claims.tenantId());
            }
        }
        return null;
    }

    private static boolean isPrivilegedOpsEndpoint(String path) {
        return path != null && (path.startsWith("/actuator/prometheus")
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/swagger-ui"));
    }

    private static boolean isAuthorized(String role, String method, String path) {
        if ("ADMIN".equals(role)) {
            return true;
        }
        if (isPrivilegedOpsEndpoint(path)) {
            return false;
        }
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return true;
        }
        if ("OPERATOR".equals(role)) {
            if ("/api/workflows".equals(path) || "/api/v1/workflows".equals(path)) {
                return false;
            }
            if ((path.startsWith("/api/workflows/") || path.startsWith("/api/v1/workflows/"))
                    && path.endsWith("/archive")) {
                return false;
            }
            return !"DELETE".equalsIgnoreCase(method) && !"PATCH".equalsIgnoreCase(method);
        }
        return false;
    }

    private static String extractDirectOrBearer(HttpServletRequest request) {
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

    private static void writeProblem(
            HttpServletResponse response,
            int status,
            String type,
            String title,
            String detail
    ) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(
                ("{\"type\":\"%s\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\"}")
                        .formatted(type, title, status, detail.replace("\"", "'"))
        );
    }

    private record AuthPrincipal(String subject, String role, String tenantId) {
    }
}
