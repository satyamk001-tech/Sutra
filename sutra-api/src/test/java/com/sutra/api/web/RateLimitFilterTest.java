package com.sutra.api.web;

import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    @Test
    void rejectsRequestsBeyondBucketCapacityAndRefillsOverTime() throws Exception {
        AtomicLong nowNanos = new AtomicLong(1_000_000_000L);
        RateLimitFilter filter = new RateLimitFilter(true, 2, 1, nowNanos::get);
        TenantAndTraceContext.set("tenant-r", "trace-r");
        try {
            MockHttpServletRequest req1 = new MockHttpServletRequest("GET", "/api/v1/workflows");
            req1.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse res1 = new MockHttpServletResponse();
            filter.doFilter(req1, res1, new MockFilterChain());
            assertThat(res1.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
            assertThat(res1.getHeader("X-RateLimit-Limit")).isEqualTo("2");
            assertThat(res1.getHeader("X-RateLimit-Remaining")).isEqualTo("1");

            MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/api/v1/workflows");
            req2.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse res2 = new MockHttpServletResponse();
            filter.doFilter(req2, res2, new MockFilterChain());
            assertThat(res2.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
            assertThat(res2.getHeader("X-RateLimit-Remaining")).isEqualTo("0");

            MockHttpServletRequest req3 = new MockHttpServletRequest("GET", "/api/v1/workflows");
            req3.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse res3 = new MockHttpServletResponse();
            filter.doFilter(req3, res3, new MockFilterChain());
            assertThat(res3.getStatus()).isEqualTo(429);
            assertThat(res3.getHeader("Retry-After")).isEqualTo("1");
            assertThat(res3.getContentAsString()).contains("urn:sutra:problem:rate-limited");

            // Advance clock by 1 second (1 token refilled)
            nowNanos.addAndGet(1_000_000_000L);
            MockHttpServletRequest req4 = new MockHttpServletRequest("GET", "/api/v1/workflows");
            req4.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse res4 = new MockHttpServletResponse();
            filter.doFilter(req4, res4, new MockFilterChain());
            assertThat(res4.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
        } finally {
            TenantAndTraceContext.clear();
        }
    }
}
