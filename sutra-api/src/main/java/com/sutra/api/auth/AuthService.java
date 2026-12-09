package com.sutra.api.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Handles secure user registration (BCrypt), login with progressive lockout,
 * HS256 JWT issuance, refresh-token rotation with reuse detection, and logout revocation.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX = HexFormat.of();

    private final JdbcUserAuthDao userAuthDao;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockoutDuration;
    private final Duration refreshTokenTtl;

    @Autowired
    public AuthService(
            JdbcUserAuthDao userAuthDao,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ObjectProvider<Clock> clockProvider,
            @Value("${sutra.security.lockout.max-attempts:5}") int maxFailedAttempts,
            @Value("${sutra.security.lockout.duration:15m}") Duration lockoutDuration,
            @Value("${sutra.security.jwt.refresh-ttl:7d}") Duration refreshTokenTtl
    ) {
        this(
                userAuthDao,
                passwordEncoder,
                jwtTokenService,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                maxFailedAttempts,
                lockoutDuration,
                refreshTokenTtl
        );
    }

    public AuthService(
            JdbcUserAuthDao userAuthDao,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            Clock clock,
            int maxFailedAttempts,
            Duration lockoutDuration,
            Duration refreshTokenTtl
    ) {
        this.userAuthDao = Objects.requireNonNull(userAuthDao, "userAuthDao must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.jwtTokenService = Objects.requireNonNull(jwtTokenService, "jwtTokenService must not be null");
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.maxFailedAttempts = Math.max(2, maxFailedAttempts);
        this.lockoutDuration = (lockoutDuration != null && !lockoutDuration.isNegative() && !lockoutDuration.isZero())
                ? lockoutDuration
                : Duration.ofMinutes(15);
        this.refreshTokenTtl = (refreshTokenTtl != null && !refreshTokenTtl.isNegative() && !refreshTokenTtl.isZero())
                ? refreshTokenTtl
                : Duration.ofDays(7);
    }

    @Transactional
    public AuthModels.UserSummaryResponse register(String rawUsername, String rawPassword, String rawTenantId) {
        String username = normalizeUsername(rawUsername);
        validatePasswordStrength(rawPassword);
        String tenantId = normalizeTenantId(rawTenantId);

        if (userAuthDao.existsByUsername(username)) {
            throw new AuthException(
                    HttpStatus.CONFLICT,
                    "urn:sutra:problem:username-exists",
                    "Username already exists",
                    "An account with that username already exists"
            );
        }

        UUID userId = UUID.randomUUID();
        Instant now = clock.instant();
        String hash = passwordEncoder.encode(rawPassword);
        // Self-registration always assigns least-privilege VIEWER role
        userAuthDao.insertUser(userId, username, hash, "VIEWER", tenantId, now);
        log.info("SECURITY_EVENT=USER_REGISTERED userId={} username={} tenantId={} role=VIEWER",
                userId, username, tenantId);
        return new AuthModels.UserSummaryResponse(userId, username, "VIEWER", tenantId, now);
    }

    @Transactional(noRollbackFor = AuthException.class)
    public AuthModels.AuthTokenResponse login(String rawUsername, String rawPassword) {
        String username = normalizeUsername(rawUsername);
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw invalidCredentials();
        }
        Instant now = clock.instant();
        AuthModels.UserAccountRecord user = userAuthDao.findByUsername(username)
                .orElseThrow(() -> {
                    log.warn("SECURITY_EVENT=LOGIN_FAILED_UNKNOWN_USER username={}", username);
                    return invalidCredentials();
                });

        if (!user.enabled()) {
            log.warn("SECURITY_EVENT=LOGIN_DISABLED_ACCOUNT userId={}", user.id());
            throw invalidCredentials();
        }
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(now)) {
            log.warn("SECURITY_EVENT=LOGIN_BLOCKED_LOCKED userId={} lockedUntil={}", user.id(), user.lockedUntil());
            throw new AuthException(
                    HttpStatus.LOCKED,
                    "urn:sutra:problem:account-locked",
                    "Account temporarily locked",
                    "Account is temporarily locked due to repeated failed login attempts"
            );
        }

        if (!passwordEncoder.matches(rawPassword, user.passwordHash())) {
            int nextAttempts = user.failedLoginAttempts() + 1;
            Instant lockUntil = nextAttempts >= maxFailedAttempts ? now.plus(lockoutDuration) : null;
            userAuthDao.recordLoginFailure(user.id(), nextAttempts, lockUntil, now);
            if (lockUntil != null) {
                log.warn("SECURITY_EVENT=ACCOUNT_LOCKED userId={} attempts={} lockedUntil={}",
                        user.id(), nextAttempts, lockUntil);
            } else {
                log.warn("SECURITY_EVENT=LOGIN_FAILED_BAD_PASSWORD userId={} attempts={}",
                        user.id(), nextAttempts);
            }
            throw invalidCredentials();
        }

        if (user.failedLoginAttempts() > 0 || user.lockedUntil() != null) {
            userAuthDao.resetLoginFailures(user.id(), now);
        }

        return issueTokenPair(user, now);
    }

    @Transactional(noRollbackFor = AuthException.class)
    public AuthModels.AuthTokenResponse refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw invalidRefreshToken();
        }
        Instant now = clock.instant();
        String hash = sha256Hex(rawRefreshToken.trim());
        AuthModels.RefreshTokenRecord existing = userAuthDao.findRefreshTokenByHash(hash)
                .orElseThrow(AuthService::invalidRefreshToken);

        if (existing.revokedAt() != null) {
            // Replay of an already rotated/revoked refresh token invalidates the entire session family
            userAuthDao.revokeAllRefreshTokensForUser(existing.userId(), now);
            log.warn("SECURITY_EVENT=REFRESH_TOKEN_REUSE_DETECTED userId={} tokenId={}",
                    existing.userId(), existing.id());
            throw invalidRefreshToken();
        }
        if (!existing.expiresAt().isAfter(now)) {
            throw invalidRefreshToken();
        }

        AuthModels.UserAccountRecord user = userAuthDao.findById(existing.userId())
                .filter(AuthModels.UserAccountRecord::enabled)
                .orElseThrow(AuthService::invalidRefreshToken);

        UUID newTokenId = UUID.randomUUID();
        String newRawRefresh = generateOpaqueToken();
        String newHash = sha256Hex(newRawRefresh);
        userAuthDao.insertRefreshToken(newTokenId, user.id(), newHash, now.plus(refreshTokenTtl), now);
        userAuthDao.markRefreshTokenRotated(existing.id(), newTokenId, now);

        String accessToken = jwtTokenService.issueAccessToken(user.id(), user.username(), user.role(), user.tenantId());
        return new AuthModels.AuthTokenResponse(
                "Bearer",
                accessToken,
                jwtTokenService.accessTokenTtlSeconds(),
                newRawRefresh,
                user.username(),
                user.role(),
                user.tenantId()
        );
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String hash = sha256Hex(rawRefreshToken.trim());
        userAuthDao.findRefreshTokenByHash(hash).ifPresent(token -> {
            if (token.revokedAt() == null) {
                userAuthDao.markRefreshTokenRotated(token.id(), null, clock.instant());
            }
        });
    }

    private AuthModels.AuthTokenResponse issueTokenPair(AuthModels.UserAccountRecord user, Instant now) {
        String accessToken = jwtTokenService.issueAccessToken(user.id(), user.username(), user.role(), user.tenantId());
        String rawRefresh = generateOpaqueToken();
        userAuthDao.insertRefreshToken(
                UUID.randomUUID(),
                user.id(),
                sha256Hex(rawRefresh),
                now.plus(refreshTokenTtl),
                now
        );
        return new AuthModels.AuthTokenResponse(
                "Bearer",
                accessToken,
                jwtTokenService.accessTokenTtlSeconds(),
                rawRefresh,
                user.username(),
                user.role(),
                user.tenantId()
        );
    }

    private static String normalizeUsername(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("username must not be blank");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() < 3 || normalized.length() > 120 || !normalized.matches("^[a-z0-9._@-]+$")) {
            throw new IllegalArgumentException("username must be 3-120 alphanumeric/._@- characters");
        }
        return normalized;
    }

    private static void validatePasswordStrength(String password) {
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw new IllegalArgumentException("password must be between 12 and 128 characters");
        }
    }

    private static String normalizeTenantId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "default";
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 120 || !trimmed.matches("^[a-zA-Z0-9._-]+$")) {
            throw new IllegalArgumentException("tenantId contains invalid characters");
        }
        return trimmed;
    }

    private static String generateOpaqueToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return URL_ENCODER.encodeToString(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 hashing unavailable", ex);
        }
    }

    private static AuthException invalidCredentials() {
        return new AuthException(
                HttpStatus.UNAUTHORIZED,
                "urn:sutra:problem:invalid-credentials",
                "Invalid credentials",
                "Invalid username or password"
        );
    }

    private static AuthException invalidRefreshToken() {
        return new AuthException(
                HttpStatus.UNAUTHORIZED,
                "urn:sutra:problem:invalid-refresh-token",
                "Invalid refresh token",
                "Refresh token is invalid, expired, or revoked"
        );
    }
}
