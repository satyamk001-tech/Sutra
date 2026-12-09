package com.sutra.api.auth;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JwtTokenServiceTest {

    private static final String SECRET_V1 = "sutra-primary-signing-key-at-least-32-bytes-long-v1";
    private static final String SECRET_V2 = "sutra-rotated-signing-key-at-least-32-bytes-long-v2";
    private static final String ISSUER = "https://auth.sutra.local";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-10T00:00:00Z");

    @Test
    void issuesAndVerifiesHs256TokenWithClaims() {
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        JwtTokenService service = new JwtTokenService(
                SECRET_V1, "", ISSUER, Duration.ofMinutes(15), JsonMapper.builder().build(), clock);

        UUID userId = UUID.randomUUID();
        String jwt = service.issueAccessToken(userId, "alice", "ADMIN", "tenant-a");

        JwtTokenService.VerifiedJwtClaims claims = service.verifyAccessToken(jwt);
        assertThat(claims).isNotNull();
        assertThat(claims.subject()).isEqualTo(userId.toString());
        assertThat(claims.role()).isEqualTo("ADMIN");
        assertThat(claims.tenantId()).isEqualTo("tenant-a");
        assertThat(claims.expiresAt()).isEqualTo(FIXED_NOW.plusSeconds(900));
    }

    @Test
    void supportsDualKeyRotationViaPreviousSecret() {
        Clock clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        JwtTokenService oldIssuer = new JwtTokenService(
                SECRET_V1, "", ISSUER, Duration.ofMinutes(15), JsonMapper.builder().build(), clock);
        UUID userId = UUID.randomUUID();
        String legacyToken = oldIssuer.issueAccessToken(userId, "alice", "OPERATOR", "default");

        JwtTokenService rotatedService = new JwtTokenService(
                SECRET_V2, SECRET_V1, ISSUER, Duration.ofMinutes(15), JsonMapper.builder().build(), clock);

        assertThat(rotatedService.verifyAccessToken(legacyToken)).isNotNull();
        String freshToken = rotatedService.issueAccessToken(userId, "alice", "OPERATOR", "default");
        assertThat(rotatedService.verifyAccessToken(freshToken)).isNotNull();
        assertThat(oldIssuer.verifyAccessToken(freshToken)).isNull();
    }

    @Test
    void rejectsExpiredTokenWrongIssuerAndAlgNoneConfusion() {
        Clock issueClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        JwtTokenService issuer = new JwtTokenService(
                SECRET_V1, "", ISSUER, Duration.ofSeconds(30), JsonMapper.builder().build(), issueClock);
        String jwt = issuer.issueAccessToken(UUID.randomUUID(), "bob", "VIEWER", "default");

        JwtTokenService futureVerifier = new JwtTokenService(
                SECRET_V1, "", ISSUER, Duration.ofSeconds(30), JsonMapper.builder().build(),
                Clock.fixed(FIXED_NOW.plusSeconds(31), ZoneOffset.UTC));
        assertThat(futureVerifier.verifyAccessToken(jwt)).isNull();

        JwtTokenService wrongIssuerVerifier = new JwtTokenService(
                SECRET_V1, "", "https://other.local", Duration.ofSeconds(30), JsonMapper.builder().build(), issueClock);
        assertThat(wrongIssuerVerifier.verifyAccessToken(jwt)).isNull();

        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String algNone = encoder.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "."
                + encoder.encodeToString(("{\"sub\":\"u1\",\"iss\":\"" + ISSUER + "\",\"exp\":"
                + FIXED_NOW.plusSeconds(600).getEpochSecond() + "}").getBytes(StandardCharsets.UTF_8))
                + ".";
        assertThat(issuer.verifyAccessToken(algNone)).isNull();
    }
}
