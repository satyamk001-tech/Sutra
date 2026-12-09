package com.sutra.api.web;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiKeyAuthFilterTest {

    @Test
    void passesThroughWhenDisabled() throws Exception {
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(false, "");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/workflows");
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(req, res, chain);

        assertThat(chain.getRequest()).isSameAs(req);
    }

    @Test
    void rejectsEnabledWithoutConfiguredKey() {
        assertThatThrownBy(() -> new ApiKeyAuthFilter(true, "   "))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void enforcesApiKeyOnApiPathsAndLeavesActuatorOpen() throws Exception {
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(true, "sutra-secret-token");

        MockHttpServletRequest missingKey = new MockHttpServletRequest("GET", "/api/workflows");
        MockHttpServletResponse deniedRes = new MockHttpServletResponse();
        filter.doFilter(missingKey, deniedRes, new MockFilterChain());
        assertThat(deniedRes.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);
        assertThat(deniedRes.getContentType()).isEqualTo("application/problem+json");
        assertThat(deniedRes.getContentAsString()).contains("Missing or invalid authentication credentials");

        MockHttpServletRequest headerKey = new MockHttpServletRequest("GET", "/api/workflows");
        headerKey.addHeader(ApiKeyAuthFilter.API_KEY_HEADER, "sutra-secret-token");
        MockFilterChain headerChain = new MockFilterChain();
        filter.doFilter(headerKey, new MockHttpServletResponse(), headerChain);
        assertThat(headerChain.getRequest()).isSameAs(headerKey);

        MockHttpServletRequest bearerKey = new MockHttpServletRequest("POST", "/api/outbox/relay");
        bearerKey.addHeader("Authorization", "Bearer sutra-secret-token");
        MockFilterChain bearerChain = new MockFilterChain();
        filter.doFilter(bearerKey, new MockHttpServletResponse(), bearerChain);
        assertThat(bearerChain.getRequest()).isSameAs(bearerKey);

        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/actuator/health");
        MockFilterChain healthChain = new MockFilterChain();
        filter.doFilter(healthReq, new MockHttpServletResponse(), healthChain);
        assertThat(healthChain.getRequest()).isSameAs(healthReq);
    }

    @Test
    void enforcesRbacAndHs256OidcJwtClaimsAndIgnoresClientRoleSpoofing() throws Exception {
        String hmacSecret = "super-secret-oidc-hmac-key-256-bits-long";
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(
                true,
                "sutra-api-key",
                true,
                "VIEWER",
                hmacSecret,
                "https://auth.sutra.local",
                tools.jackson.databind.json.JsonMapper.builder().build()
        );

        // Even if caller injects X-Sutra-Role: ADMIN header, server-configured VIEWER API key cannot mutate
        MockHttpServletRequest viewerWrite = new MockHttpServletRequest("POST", "/api/workflows/123/runs");
        viewerWrite.addHeader(ApiKeyAuthFilter.API_KEY_HEADER, "sutra-api-key");
        viewerWrite.addHeader("X-Sutra-Role", "ADMIN");
        MockHttpServletResponse viewerWriteRes = new MockHttpServletResponse();
        filter.doFilter(viewerWrite, viewerWriteRes, new MockFilterChain());
        assertThat(viewerWriteRes.getStatus()).isEqualTo(HttpServletResponse.SC_FORBIDDEN);

        // OPERATOR via valid HS256 OIDC JWT can start run and locks tenant_id claim
        String jwt = signHs256Jwt(
                hmacSecret,
                "{\"iss\":\"https://auth.sutra.local\",\"sub\":\"ops-1\",\"role\":\"OPERATOR\",\"tenant_id\":\"tenant-eu\",\"exp\":4102444800}"
        );
        MockHttpServletRequest opRun = new MockHttpServletRequest("POST", "/api/workflows/123/runs");
        opRun.addHeader("Authorization", "Bearer " + jwt);
        MockHttpServletResponse opRunRes = new MockHttpServletResponse();
        MockFilterChain opChain = new MockFilterChain();
        try {
            filter.doFilter(opRun, opRunRes, opChain);
            assertThat(opChain.getRequest()).isSameAs(opRun);
            assertThat(TenantAndTraceContext.currentTenantId()).isEqualTo("tenant-eu");
            assertThat(TenantAndTraceContext.isTenantLocked()).isTrue();
            assertThat(opRunRes.getHeader(TenantAndTraceFilter.TENANT_HEADER)).isEqualTo("tenant-eu");
        } finally {
            TenantAndTraceContext.clear();
        }

        // JWT missing mandatory exp claim is rejected
        String noExpJwt = signHs256Jwt(
                hmacSecret,
                "{\"iss\":\"https://auth.sutra.local\",\"sub\":\"ops-1\",\"role\":\"ADMIN\"}"
        );
        MockHttpServletRequest noExpReq = new MockHttpServletRequest("POST", "/api/workflows");
        noExpReq.addHeader("Authorization", "Bearer " + noExpJwt);
        MockHttpServletResponse noExpRes = new MockHttpServletResponse();
        filter.doFilter(noExpReq, noExpRes, new MockFilterChain());
        assertThat(noExpRes.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);

        // OPERATOR cannot archive workflows
        MockHttpServletRequest opArchive = new MockHttpServletRequest("POST", "/api/workflows/123/archive");
        opArchive.addHeader("Authorization", "Bearer " + jwt);
        MockHttpServletResponse opArchiveRes = new MockHttpServletResponse();
        filter.doFilter(opArchive, opArchiveRes, new MockFilterChain());
        assertThat(opArchiveRes.getStatus()).isEqualTo(HttpServletResponse.SC_FORBIDDEN);
        TenantAndTraceContext.clear();
    }

    @Test
    void protectsPrometheusDocsAndSwaggerBehindAdminRoleWhenSecurityEnabled() throws Exception {
        String secret = "sutra-oidc-test-secret-at-least-32-bytes-long";
        long futureExp = java.time.Instant.now().plusSeconds(300).getEpochSecond();
        ApiKeyAuthFilter filter = new ApiKeyAuthFilter(
                true, "valid-key", true, "ADMIN", secret, "https://auth.sutra.local",
                tools.jackson.databind.json.JsonMapper.builder().build());

        MockHttpServletRequest unauthProm = new MockHttpServletRequest("GET", "/actuator/prometheus");
        MockHttpServletResponse unauthPromRes = new MockHttpServletResponse();
        filter.doFilter(unauthProm, unauthPromRes, new MockFilterChain());
        assertThat(unauthPromRes.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);

        String operatorJwt = signHs256Jwt(secret,
                "{\"sub\":\"op-1\",\"role\":\"OPERATOR\",\"tenant_id\":\"default\",\"iss\":\"https://auth.sutra.local\",\"exp\":" + futureExp + "}");
        MockHttpServletRequest opDocs = new MockHttpServletRequest("GET", "/v3/api-docs");
        opDocs.addHeader("Authorization", "Bearer " + operatorJwt);
        MockHttpServletResponse opDocsRes = new MockHttpServletResponse();
        filter.doFilter(opDocs, opDocsRes, new MockFilterChain());
        assertThat(opDocsRes.getStatus()).isEqualTo(HttpServletResponse.SC_FORBIDDEN);

        MockHttpServletRequest adminProm = new MockHttpServletRequest("GET", "/actuator/prometheus");
        adminProm.addHeader("X-Sutra-Api-Key", "valid-key");
        MockHttpServletResponse adminPromRes = new MockHttpServletResponse();
        MockFilterChain adminChain = new MockFilterChain();
        filter.doFilter(adminProm, adminPromRes, adminChain);
        assertThat(adminPromRes.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
        assertThat(adminChain.getRequest()).isNotNull();
        TenantAndTraceContext.clear();
    }

    private static String signHs256Jwt(String secret, String payloadJson) throws Exception {
        java.util.Base64.Encoder encoder = java.util.Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(payloadJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = encoder.encodeToString(mac.doFinal(signingInput.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }
}
