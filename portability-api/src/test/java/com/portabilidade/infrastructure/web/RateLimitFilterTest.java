package com.portabilidade.infrastructure.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Fase 4: rate limiting por IP (Bucket4j) — burst, 429 RFC 7807 e isenção de actuator.
 */
class RateLimitFilterTest {

    @Test
    void allowsBurstThenRejectsWith429AndRetryAfter() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(3, 1); // burst 3, refill lento
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/v1/portabilidade/consultar");
        req.setRemoteAddr("10.0.0.1");

        for (int i = 0; i < 3; i++) {
            MockHttpServletResponse ok = new MockHttpServletResponse();
            filter.doFilter(req, ok, new MockFilterChain());
            assertEquals(200, ok.getStatus(), "requisicao " + i + " deveria passar no burst");
        }

        MockHttpServletResponse limited = new MockHttpServletResponse();
        filter.doFilter(req, limited, new MockFilterChain());
        assertEquals(429, limited.getStatus());
        assertNotNull(limited.getHeader("Retry-After"));
        assertEquals("3", limited.getHeader("X-RateLimit-Limit"));
        assertEquals("0", limited.getHeader("X-RateLimit-Remaining"));
        String body = limited.getContentAsString();
        assert body.contains("\"status\":429") && body.contains("Too Many Requests");
    }

    @Test
    void differentIpsGetIndependentBuckets() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 1);
        MockHttpServletRequest a = new MockHttpServletRequest("GET", "/v1/x");
        a.setRemoteAddr("10.0.0.1");
        MockHttpServletRequest b = new MockHttpServletRequest("GET", "/v1/x");
        b.setRemoteAddr("10.0.0.2");

        MockHttpServletResponse r1 = new MockHttpServletResponse();
        filter.doFilter(a, r1, new MockFilterChain());
        assertEquals(200, r1.getStatus());

        MockHttpServletResponse r2 = new MockHttpServletResponse();
        filter.doFilter(b, r2, new MockFilterChain());
        assertEquals(200, r2.getStatus(), "IPs diferentes possuem buckets independentes");
    }

    @Test
    void actuatorAndSwaggerAreExempt() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(1, 1);
        for (String path : new String[]{"/actuator/health", "/swagger-ui.html", "/v3/api-docs"}) {
            for (int i = 0; i < 5; i++) {
                MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
                req.setRemoteAddr("10.0.0.9");
                MockHttpServletResponse res = new MockHttpServletResponse();
                filter.doFilter(req, res, new MockFilterChain());
                assertEquals(200, res.getStatus(), path + " nao deve sofrer rate limit");
            }
        }
    }

    @Test
    void xForwardedForTakesFirstProxyIp() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Forwarded-For", "203.0.113.7, 70.41.3.18");
        req.setRemoteAddr("10.0.0.1");
        assertEquals("203.0.113.7", RateLimitFilter.clientIp(req));
    }
}
