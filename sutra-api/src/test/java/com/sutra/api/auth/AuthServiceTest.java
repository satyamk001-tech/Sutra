package com.sutra.api.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-10T01:00:00Z");
    private static final String SECRET = "sutra-auth-service-test-secret-key-32-bytes";

    @Mock
    private JdbcUserAuthDao userAuthDao;

    private PasswordEncoder passwordEncoder;
    private JwtTokenService jwtTokenService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder(4);
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        jwtTokenService = new JwtTokenService(
                SECRET, "", "https://sutra.local", Duration.ofMinutes(15), JsonMapper.builder().build(), clock);
        authService = new AuthService(
                userAuthDao, passwordEncoder, jwtTokenService, clock, 3, Duration.ofMinutes(15), Duration.ofDays(7));
    }

    @Test
    void registersUserWithLeastPrivilegeViewerRoleAndBcryptHash() {
        when(userAuthDao.existsByUsername("alice")).thenReturn(false);

        AuthModels.UserSummaryResponse user = authService.register(" Alice ", "CorrectHorseBattery1!", "tenant-alpha");

        assertThat(user.username()).isEqualTo("alice");
        assertThat(user.role()).isEqualTo("VIEWER");
        assertThat(user.tenantId()).isEqualTo("tenant-alpha");
        verify(userAuthDao).insertUser(any(), eq("alice"), any(), eq("VIEWER"), eq("tenant-alpha"), eq(FIXED_NOW));
    }

    @Test
    void tracksFailedAttemptsAndLocksAccountAtThreshold() {
        UUID userId = UUID.randomUUID();
        String hash = passwordEncoder.encode("CorrectHorseBattery1!");
        AuthModels.UserAccountRecord user = new AuthModels.UserAccountRecord(
                userId, "alice", hash, "OPERATOR", "tenant-alpha", true, 2, null, FIXED_NOW);

        when(userAuthDao.findByUsername("alice")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login("alice", "wrong-password"))
                .isInstanceOf(AuthException.class)
                .hasMessageContaining("Invalid username or password");

        verify(userAuthDao).recordLoginFailure(userId, 3, FIXED_NOW.plus(Duration.ofMinutes(15)), FIXED_NOW);
    }

    @Test
    void rotatesRefreshTokenAndRevokesFamilyOnReuse() {
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        String hash = passwordEncoder.encode("CorrectHorseBattery1!");
        AuthModels.UserAccountRecord user = new AuthModels.UserAccountRecord(
                userId, "alice", hash, "ADMIN", "default", true, 0, null, FIXED_NOW);

        when(userAuthDao.findByUsername("alice")).thenReturn(Optional.of(user));
        AuthModels.AuthTokenResponse initial = authService.login("alice", "CorrectHorseBattery1!");
        assertThat(initial.accessToken()).isNotBlank();
        assertThat(initial.refreshToken()).isNotBlank();

        AuthModels.RefreshTokenRecord activeRecord = new AuthModels.RefreshTokenRecord(
                tokenId, userId, "ignored-hash", FIXED_NOW.plus(Duration.ofDays(7)), null, null);
        when(userAuthDao.findRefreshTokenByHash(any())).thenReturn(Optional.of(activeRecord));
        when(userAuthDao.findById(userId)).thenReturn(Optional.of(user));

        AuthModels.AuthTokenResponse rotated = authService.refresh(initial.refreshToken());
        assertThat(rotated.refreshToken()).isNotBlank().isNotEqualTo(initial.refreshToken());
        verify(userAuthDao).markRefreshTokenRotated(eq(tokenId), any(), eq(FIXED_NOW));

        // Replaying a revoked refresh token must revoke all user tokens
        AuthModels.RefreshTokenRecord revokedRecord = new AuthModels.RefreshTokenRecord(
                tokenId, userId, "ignored-hash", FIXED_NOW.plus(Duration.ofDays(7)), FIXED_NOW, UUID.randomUUID());
        when(userAuthDao.findRefreshTokenByHash(any())).thenReturn(Optional.of(revokedRecord));

        assertThatThrownBy(() -> authService.refresh(initial.refreshToken()))
                .isInstanceOf(AuthException.class);
        verify(userAuthDao).revokeAllRefreshTokensForUser(userId, FIXED_NOW);
    }

    @Test
    void logoutRevokesRefreshTokenWhenActive() {
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        AuthModels.RefreshTokenRecord activeRecord = new AuthModels.RefreshTokenRecord(
                tokenId, userId, "hash", FIXED_NOW.plus(Duration.ofDays(7)), null, null);
        when(userAuthDao.findRefreshTokenByHash(any())).thenReturn(Optional.of(activeRecord));

        authService.logout("some-refresh-token");

        verify(userAuthDao).markRefreshTokenRotated(tokenId, null, FIXED_NOW);
    }
}
