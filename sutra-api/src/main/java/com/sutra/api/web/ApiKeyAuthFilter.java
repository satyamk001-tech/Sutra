package com.sutra.api.web;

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
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;

/**
 * Control-plane authentication and RBAC filter supporting constant-time API keys with
 * server-configured role assignment (never trusting caller role headers), HS256 OIDC JWT
 * verification, role enforcement ({@code ADMIN}, {@code OPERATOR}, {@code VIEWER}), and
 * verified JWT {@code tenant_id} claim locking.
 */
@Component
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthFilter.class);
    public static final String API_KEY_HEADER = "X-Sutra-Api-Key";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final boolean enabled;
    private final byte[] expectedKeyBytes;
    private final String configuredApiKeyRole;
    private final boolean rbacEnabled;
    private final byte[] oidcHmacSecretBytes;
    private final String expectedIssuer;
    private final JsonMapper jsonMapper;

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
            @Value("${sutra.security.oidc.issuer:}") String expectedIssuer,
            ObjectProvider<JsonMapper> jsonMapperProvider
    ) {
        this(
                enabled,
                apiKey,
                rbacEnabled,
                apiKeyRole,
                oidcHmacSecret,
                expectedIssuer,
                jsonMapperProvider != null
                        ? jsonMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build()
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
        this.enabled = enabled;
        String normalizedKey = apiKey != null ? apiKey.trim() : "";
        String normalizedOidc = oidcHmacSecret != null ? oidcHmacSecret.trim() : "";
        if (enabled && normalizedKey.isEmpty() && normalizedOidc.isEmpty()) {
            throw new IllegalStateException(
                    "Configure sutra.security.api-key or sutra.security.oidc.hmac-secret when sutra.security.enabled=true");
        }
        this.expectedKeyBytes = normalizedKey.getBytes(StandardCharsets.UTF_8);
        this.rbacEnabled = rbacEnabled;
        this.configuredApiKeyRole = parseRole(apiKeyRole);
        this.oidcHmacSecretBytes = normalizedOidc.getBytes(StandardCharsets.UTF_8);
        this.expectedIssuer = expectedIssuer != null ? expectedIssuer.trim() : "";
        this.jsonMapper = jsonMapper != null ? jsonMapper : JsonMapper.builder().build();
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
        AuthPrincipal principal = authenticate(request);
        if (principal == null) {
            log.warn("SECURITY_EVENT=AUTH_FAILED method={} uri={} correlationId={}",
                    request.getMethod(), request.getRequestURI(), MDC.get(CorrelationIdFilter.MDC_KEY));
            writeProblem(
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "urn:sutra:problem:unauthorized",
                    "Unauthorized",
                    "Missing or invalid X-Sutra-Api-Key header"
            );
            return;
        }

        TenantAndTraceContext.setAuthenticatedRole(principal.role());
        if (principal.tenantId() != null) {
            TenantAndTraceContext.lockAuthenticatedTenant(principal.tenantId());
            MDC.put("tenantId", principal.tenantId());
            response.setHeader(TenantAndTraceFilter.TENANT_HEADER, principal.tenantId());
        }

        if (rbacEnabled && !isAuthorized(principal.role(), request.getMethod(), request.getRequestURI())) {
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

        filterChain.doFilter(request, response);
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
            return new AuthPrincipal(configuredApiKeyRole, null);
        }
        if (oidcHmacSecretBytes.length > 0 && presentedKey.chars().filter(c -> c == '.').count() == 2) {
            return verifyHs256Jwt(presentedKey);
        }
        return null;
    }

    private AuthPrincipal verifyHs256Jwt(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length != 3) {
                return null;
            }
            String signingInput = parts[0] + "." + parts[1];
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(oidcHmacSecretBytes, "HmacSHA256"));
            byte[] expectedSig = mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
            byte[] actualSig = URL_DECODER.decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return null;
            }

            JsonNode header = jsonMapper.readTree(URL_DECODER.decode(parts[0]));
            if (!"HS256".equalsIgnoreCase(header.path("alg").asString(""))) {
                return null;
            }

            JsonNode claims = jsonMapper.readTree(URL_DECODER.decode(parts[1]));
            if (!claims.hasNonNull("exp")) {
                return null;
            }
            long expEpoch = claims.get("exp").asLong(0L);
            if (Instant.now().getEpochSecond() >= expEpoch) {
                return null;
            }
            if (!expectedIssuer.isEmpty() && !expectedIssuer.equals(claims.path("iss").asString(""))) {
                return null;
            }

            String role = resolveJwtRole(claims);
            String tenantId = claims.path("tenant_id").asString(null);
            return new AuthPrincipal(role, (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : null);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String resolveJwtRole(JsonNode claims) {
        if (claims.hasNonNull("role")) {
            return parseRole(claims.get("role").asString());
        }
        JsonNode rolesNode = claims.get("roles");
        if (rolesNode != null && rolesNode.isArray()) {
            Set<String> found = new java.util.HashSet<>();
            rolesNode.forEach(item -> found.add(parseRole(item.asString(""))));
            if (found.contains("ADMIN")) {
                return "ADMIN";
            }
            if (found.contains("OPERATOR")) {
                return "OPERATOR";
            }
            if (found.contains("VIEWER")) {
                return "VIEWER";
            }
        }
        return "VIEWER";
    }

    private static String parseRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return "VIEWER";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if ("ADMIN".equals(upper) || "OPERATOR".equals(upper) || "VIEWER".equals(upper)) {
            return upper;
        }
        return "VIEWER";
    }

    private static boolean isAuthorized(String role, String method, String path) {
        if ("ADMIN".equals(role)) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return true;
        }
        if ("OPERATOR".equals(role)) {
            if ("/api/workflows".equals(path)) {
                return false;
            }
            if (path.startsWith("/api/workflows/") && path.endsWith("/archive")) {
                return false;
            }
            return true;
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

    private record AuthPrincipal(String role, String tenantId) {
    }
}
