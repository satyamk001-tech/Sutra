package com.sutra.api.web;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Enforces fail-closed credential hygiene at startup when {@code sutra.security.enabled=true},
 * rejecting missing secrets, short HMAC keys, and known placeholder literals.
 */
@Component
public class SecurityStartupValidator implements InitializingBean {

    private static final Set<String> PLACEHOLDER_SECRETS = Set.of(
            "change-me",
            "change-me-in-production",
            "changeme",
            "secret",
            "dev-secret",
            "sutra_dev_password",
            "password",
            "default"
    );

    private final boolean securityEnabled;
    private final String apiKey;
    private final String hmacSecret;
    private final String previousHmacSecret;

    public SecurityStartupValidator(
            @Value("${sutra.security.enabled:false}") boolean securityEnabled,
            @Value("${sutra.security.api-key:}") String apiKey,
            @Value("${sutra.security.oidc.hmac-secret:}") String hmacSecret,
            @Value("${sutra.security.oidc.previous-hmac-secret:}") String previousHmacSecret
    ) {
        this.securityEnabled = securityEnabled;
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.hmacSecret = hmacSecret != null ? hmacSecret.trim() : "";
        this.previousHmacSecret = previousHmacSecret != null ? previousHmacSecret.trim() : "";
    }

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    public void validate() {
        if (!securityEnabled) {
            return;
        }
        boolean hasApiKey = !apiKey.isEmpty();
        boolean hasHmac = !hmacSecret.isEmpty();
        if (!hasApiKey && !hasHmac) {
            throw new IllegalStateException(
                    "sutra.security.enabled=true requires SUTRA_API_KEY (>= 16 bytes) and/or SUTRA_OIDC_HMAC_SECRET (>= 32 bytes)");
        }
        if (hasApiKey) {
            rejectPlaceholder("sutra.security.api-key", apiKey);
            if (apiKey.getBytes(StandardCharsets.UTF_8).length < 16) {
                throw new IllegalStateException("sutra.security.api-key must be at least 16 bytes when configured");
            }
        }
        if (hasHmac) {
            rejectPlaceholder("sutra.security.oidc.hmac-secret", hmacSecret);
            if (hmacSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalStateException("sutra.security.oidc.hmac-secret must be at least 32 bytes (256-bit HS256)");
            }
        }
        if (!previousHmacSecret.isEmpty()) {
            rejectPlaceholder("sutra.security.oidc.previous-hmac-secret", previousHmacSecret);
            if (previousHmacSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalStateException("sutra.security.oidc.previous-hmac-secret must be at least 32 bytes when configured");
            }
        }
    }

    private static void rejectPlaceholder(String keyName, String value) {
        String normalized = value.toLowerCase(Locale.ROOT);
        if (PLACEHOLDER_SECRETS.contains(normalized) || normalized.contains("change-me") || normalized.contains("replace-with")) {
            throw new IllegalStateException(keyName + " must not use a placeholder or example literal when security is enabled");
        }
    }
}
