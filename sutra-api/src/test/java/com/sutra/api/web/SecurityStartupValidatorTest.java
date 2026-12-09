package com.sutra.api.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityStartupValidatorTest {

    @Test
    void allowsDevelopmentModeWhenSecurityDisabled() {
        SecurityStartupValidator validator = new SecurityStartupValidator(false, "", "", "");
        assertThatCode(validator::validate).doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingPlaceholderAndShortSecretsWhenSecurityEnabled() {
        assertThatThrownBy(() -> new SecurityStartupValidator(true, "", "", "").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requires SUTRA_API_KEY");

        assertThatThrownBy(() -> new SecurityStartupValidator(true, "change-me-in-production", "", "").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("placeholder");

        assertThatThrownBy(() -> new SecurityStartupValidator(true, "short-key", "", "").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 16 bytes");

        assertThatThrownBy(() -> new SecurityStartupValidator(true, "", "too-short-hmac", "").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void acceptsStrongSecretsWhenSecurityEnabled() {
        SecurityStartupValidator validator = new SecurityStartupValidator(
                true,
                "prod-api-key-minimum-16-chars",
                "prod-hmac-secret-at-least-32-bytes-long",
                "prev-hmac-secret-at-least-32-bytes-long"
        );
        assertThatCode(validator::validate).doesNotThrowAnyException();
    }
}
