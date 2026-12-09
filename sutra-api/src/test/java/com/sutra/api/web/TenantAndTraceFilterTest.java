package com.sutra.api.web;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class TenantAndTraceFilterTest {

    @Test
    void propagatesValidTenantAndW3cTraceparentAndCleansUpAfterRequest() throws Exception {
        TenantAndTraceFilter filter = new TenantAndTraceFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/runs");
        req.addHeader(TenantAndTraceFilter.TENANT_HEADER, "finops-prod");
        req.addHeader(
                TenantAndTraceFilter.TRACEPARENT_HEADER,
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, (request, response) -> {
            assertThat(TenantAndTraceContext.currentTenantId()).isEqualTo("finops-prod");
            assertThat(TenantAndTraceContext.currentTraceparent())
                    .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
            assertThat(MDC.get("tenantId")).isEqualTo("finops-prod");
            assertThat(MDC.get("traceId")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        });

        assertThat(res.getHeader(TenantAndTraceFilter.TENANT_HEADER)).isEqualTo("finops-prod");
        assertThat(res.getHeader(TenantAndTraceFilter.TRACEPARENT_HEADER))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(MDC.get("tenantId")).isNull();
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void generatesDefaultsWhenHeadersOmitted() throws Exception {
        TenantAndTraceFilter filter = new TenantAndTraceFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/workflows");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getHeader(TenantAndTraceFilter.TENANT_HEADER)).isEqualTo("default");
        assertThat(res.getHeader(TenantAndTraceFilter.TRACEPARENT_HEADER))
                .matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$");
    }
}
