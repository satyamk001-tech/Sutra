package com.sutra.api.auth;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal user account and refresh token persistence models (never serialized directly in API responses).
 */
public final class AuthModels {

    private AuthModels() {
    }

    public record UserAccountRecord(
            UUID id,
            String username,
            String passwordHash,
            String role,
            String tenantId,
            boolean enabled,
            int failedLoginAttempts,
            Instant lockedUntil,
            Instant createdAt
    ) {
    }

    public record RefreshTokenRecord(
            UUID id,
            UUID userId,
            String tokenHash,
            Instant expiresAt,
            Instant revokedAt,
            UUID replacedByTokenId
    ) {
    }

    public record AuthTokenResponse(
            String tokenType,
            String accessToken,
            long expiresInSeconds,
            String refreshToken,
            String username,
            String role,
            String tenantId
    ) {
    }

    public record UserSummaryResponse(
            UUID id,
            String username,
            String role,
            String tenantId,
            Instant createdAt
    ) {
    }
}
