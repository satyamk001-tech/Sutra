package com.sutra.api.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Parameterized JDBC persistence gateway for {@code users} and {@code refresh_tokens}.
 */
@Repository
public class JdbcUserAuthDao {

    private final JdbcClient jdbcClient;

    public JdbcUserAuthDao(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
    }

    public boolean existsByUsername(String username) {
        Long count = jdbcClient.sql("SELECT count(*) FROM users WHERE username = :username")
                .param("username", username)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    public void insertUser(
            UUID id,
            String username,
            String passwordHash,
            String role,
            String tenantId,
            Instant now
    ) {
        jdbcClient.sql("""
                        INSERT INTO users (
                            id, username, password_hash, role, tenant_id, enabled, failed_login_attempts, created_at, updated_at
                        ) VALUES (
                            :id, :username, :passwordHash, :role, :tenantId, TRUE, 0, :createdAt, :updatedAt
                        )
                        """)
                .param("id", id)
                .param("username", username)
                .param("passwordHash", passwordHash)
                .param("role", role)
                .param("tenantId", tenantId)
                .param("createdAt", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public Optional<AuthModels.UserAccountRecord> findByUsername(String username) {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, tenant_id, enabled,
                               failed_login_attempts, locked_until, created_at
                        FROM users
                        WHERE username = :username
                        """)
                .param("username", username)
                .query((rs, rowNum) -> new AuthModels.UserAccountRecord(
                        rs.getObject("id", UUID.class),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        rs.getString("role"),
                        rs.getString("tenant_id"),
                        rs.getBoolean("enabled"),
                        rs.getInt("failed_login_attempts"),
                        toInstant(rs.getTimestamp("locked_until")),
                        toInstant(rs.getTimestamp("created_at"))
                ))
                .optional();
    }

    public Optional<AuthModels.UserAccountRecord> findById(UUID userId) {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, tenant_id, enabled,
                               failed_login_attempts, locked_until, created_at
                        FROM users
                        WHERE id = :userId
                        """)
                .param("userId", userId)
                .query((rs, rowNum) -> new AuthModels.UserAccountRecord(
                        rs.getObject("id", UUID.class),
                        rs.getString("username"),
                        rs.getString("password_hash"),
                        rs.getString("role"),
                        rs.getString("tenant_id"),
                        rs.getBoolean("enabled"),
                        rs.getInt("failed_login_attempts"),
                        toInstant(rs.getTimestamp("locked_until")),
                        toInstant(rs.getTimestamp("created_at"))
                ))
                .optional();
    }

    public void recordLoginFailure(UUID userId, int attempts, Instant lockedUntil, Instant now) {
        jdbcClient.sql("""
                        UPDATE users
                        SET failed_login_attempts = :attempts,
                            locked_until = :lockedUntil,
                            updated_at = :now
                        WHERE id = :userId
                        """)
                .param("userId", userId)
                .param("attempts", attempts)
                .param("lockedUntil", toUtc(lockedUntil), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public void resetLoginFailures(UUID userId, Instant now) {
        jdbcClient.sql("""
                        UPDATE users
                        SET failed_login_attempts = 0,
                            locked_until = NULL,
                            updated_at = :now
                        WHERE id = :userId
                        """)
                .param("userId", userId)
                .param("now", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public void insertRefreshToken(UUID id, UUID userId, String tokenHash, Instant expiresAt, Instant now) {
        jdbcClient.sql("""
                        INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, created_at)
                        VALUES (:id, :userId, :tokenHash, :expiresAt, :createdAt)
                        """)
                .param("id", id)
                .param("userId", userId)
                .param("tokenHash", tokenHash)
                .param("expiresAt", toUtc(expiresAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("createdAt", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public Optional<AuthModels.RefreshTokenRecord> findRefreshTokenByHash(String tokenHash) {
        return jdbcClient.sql("""
                        SELECT id, user_id, token_hash, expires_at, revoked_at, replaced_by_token_id
                        FROM refresh_tokens
                        WHERE token_hash = :tokenHash
                        """)
                .param("tokenHash", tokenHash)
                .query((rs, rowNum) -> new AuthModels.RefreshTokenRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getString("token_hash"),
                        toInstant(rs.getTimestamp("expires_at")),
                        toInstant(rs.getTimestamp("revoked_at")),
                        rs.getObject("replaced_by_token_id", UUID.class)
                ))
                .optional();
    }

    public void markRefreshTokenRotated(UUID id, UUID replacedById, Instant now) {
        jdbcClient.sql("""
                        UPDATE refresh_tokens
                        SET revoked_at = :now,
                            replaced_by_token_id = :replacedById
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("replacedById", replacedById, Types.OTHER)
                .param("now", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public void revokeAllRefreshTokensForUser(UUID userId, Instant now) {
        jdbcClient.sql("""
                        UPDATE refresh_tokens
                        SET revoked_at = COALESCE(revoked_at, :now)
                        WHERE user_id = :userId
                          AND revoked_at IS NULL
                        """)
                .param("userId", userId)
                .param("now", toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant != null ? instant.atOffset(ZoneOffset.UTC) : null;
    }
}
