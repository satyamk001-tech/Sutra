package com.sutra.api.auth;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Issues and verifies HS256 JWT access tokens with strict algorithm enforcement, mandatory expiration,
 * issuer validation, and dual-key rotation verification ({@code current} + {@code previous} secret).
 */
@Component
public class JwtTokenService {

    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final byte[] primarySecretBytes;
    private final byte[] previousSecretBytes;
    private final String issuer;
    private final Duration accessTokenTtl;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    @Autowired
    public JwtTokenService(
            @Value("${sutra.security.oidc.hmac-secret:}") String primarySecret,
            @Value("${sutra.security.oidc.previous-hmac-secret:}") String previousSecret,
            @Value("${sutra.security.oidc.issuer:https://sutra.local}") String issuer,
            @Value("${sutra.security.jwt.access-ttl:15m}") Duration accessTokenTtl,
            ObjectProvider<JsonMapper> jsonMapperProvider,
            ObjectProvider<Clock> clockProvider
    ) {
        this(
                primarySecret,
                previousSecret,
                issuer,
                accessTokenTtl,
                jsonMapperProvider != null
                        ? jsonMapperProvider.getIfAvailable(() -> JsonMapper.builder().build())
                        : JsonMapper.builder().build(),
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC()
        );
    }

    public JwtTokenService(
            String primarySecret,
            String previousSecret,
            String issuer,
            Duration accessTokenTtl,
            JsonMapper jsonMapper,
            Clock clock
    ) {
        this.primarySecretBytes = primarySecret != null ? primarySecret.trim().getBytes(StandardCharsets.UTF_8) : new byte[0];
        this.previousSecretBytes = previousSecret != null ? previousSecret.trim().getBytes(StandardCharsets.UTF_8) : new byte[0];
        this.issuer = (issuer == null || issuer.isBlank()) ? "https://sutra.local" : issuer.trim();
        this.accessTokenTtl = (accessTokenTtl != null && !accessTokenTtl.isZero() && !accessTokenTtl.isNegative())
                ? accessTokenTtl
                : Duration.ofMinutes(15);
        this.jsonMapper = jsonMapper != null ? jsonMapper : JsonMapper.builder().build();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public boolean isVerificationConfigured() {
        return primarySecretBytes.length > 0 || previousSecretBytes.length > 0;
    }

    public String issueAccessToken(UUID userId, String username, String role, String tenantId) {
        if (primarySecretBytes.length < 32) {
            throw new IllegalStateException(
                    "sutra.security.oidc.hmac-secret must be configured (>= 32 bytes) to issue JWT access tokens");
        }
        Instant now = clock.instant();
        Instant exp = now.plus(accessTokenTtl);

        ObjectNode header = jsonMapper.createObjectNode();
        header.put("alg", "HS256");
        header.put("typ", "JWT");

        ObjectNode claims = jsonMapper.createObjectNode();
        claims.put("iss", issuer);
        claims.put("sub", userId.toString());
        claims.put("preferred_username", username);
        claims.put("role", normalizeRole(role));
        claims.put("tenant_id", (tenantId == null || tenantId.isBlank()) ? "default" : tenantId.trim());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", exp.getEpochSecond());
        claims.put("jti", UUID.randomUUID().toString());

        String encodedHeader = URL_ENCODER.encodeToString(jsonMapper.writeValueAsString(header).getBytes(StandardCharsets.UTF_8));
        String encodedPayload = URL_ENCODER.encodeToString(jsonMapper.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = encodedHeader + "." + encodedPayload;
        String signature = URL_ENCODER.encodeToString(hmacSha256(primarySecretBytes, signingInput));
        return signingInput + "." + signature;
    }

    public VerifiedJwtClaims verifyAccessToken(String jwt) {
        if (jwt == null || !isVerificationConfigured()) {
            return null;
        }
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length != 3) {
                return null;
            }
            String signingInput = parts[0] + "." + parts[1];
            byte[] actualSig = URL_DECODER.decode(parts[2]);

            boolean signatureValid = false;
            if (primarySecretBytes.length > 0) {
                signatureValid = MessageDigest.isEqual(hmacSha256(primarySecretBytes, signingInput), actualSig);
            }
            if (!signatureValid && previousSecretBytes.length > 0) {
                signatureValid = MessageDigest.isEqual(hmacSha256(previousSecretBytes, signingInput), actualSig);
            }
            if (!signatureValid) {
                return null;
            }

            JsonNode header = jsonMapper.readTree(URL_DECODER.decode(parts[0]));
            if (!"HS256".equals(header.path("alg").asString(""))) {
                return null;
            }

            JsonNode claims = jsonMapper.readTree(URL_DECODER.decode(parts[1]));
            if (!claims.hasNonNull("exp")) {
                return null;
            }
            long expEpoch = claims.get("exp").asLong(0L);
            if (clock.instant().getEpochSecond() >= expEpoch) {
                return null;
            }
            if (!issuer.isEmpty() && !issuer.equals(claims.path("iss").asString(""))) {
                return null;
            }

            String subject = claims.path("sub").asString("");
            if (subject.isBlank()) {
                return null;
            }
            String role = resolveJwtRole(claims);
            String tenantId = claims.path("tenant_id").asString("default");
            return new VerifiedJwtClaims(
                    subject,
                    role,
                    (tenantId == null || tenantId.isBlank()) ? "default" : tenantId.trim(),
                    Instant.ofEpochSecond(expEpoch)
            );
        } catch (Exception ex) {
            return null;
        }
    }

    public long accessTokenTtlSeconds() {
        return accessTokenTtl.toSeconds();
    }

    private static byte[] hmacSha256(byte[] secret, String input) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(input.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed computing HS256 JWT signature", ex);
        }
    }

    private static String resolveJwtRole(JsonNode claims) {
        if (claims.hasNonNull("role")) {
            return normalizeRole(claims.get("role").asString());
        }
        JsonNode rolesNode = claims.get("roles");
        if (rolesNode != null && rolesNode.isArray()) {
            Set<String> found = new java.util.HashSet<>();
            rolesNode.forEach(item -> found.add(normalizeRole(item.asString(""))));
            if (found.contains("ADMIN")) {
                return "ADMIN";
            }
            if (found.contains("OPERATOR")) {
                return "OPERATOR";
            }
        }
        return "VIEWER";
    }

    public static String normalizeRole(String raw) {
        if (raw == null || raw.isBlank()) {
            return "VIEWER";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "ADMIN", "OPERATOR", "VIEWER" -> upper;
            default -> "VIEWER";
        };
    }

    public record VerifiedJwtClaims(String subject, String role, String tenantId, Instant expiresAt) {
    }
}
