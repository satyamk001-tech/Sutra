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
        assertThat(deniedRes.getContentAsString()).contains("Missing or invalid X-Sutra-Api-Key header");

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
}
