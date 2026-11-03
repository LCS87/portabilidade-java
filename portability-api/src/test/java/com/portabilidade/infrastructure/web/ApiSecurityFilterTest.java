package com.portabilidade.infrastructure.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiSecurityFilterTest {

    @Test
    void rejectsApiWithoutKey() throws Exception {
        ApiSecurityFilter filter = new ApiSecurityFilter("segredo");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/portabilidade/consultar");
        request.setContentType("application/json");
        request.setContent("{\"numeros\":[\"11999999999\"]}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertEquals(401, response.getStatus());
        assertFalse(called.get());
        assertTrue(response.getContentAsString().contains("X-API-Key"));
    }

    @Test
    void acceptsApiWithKey() throws Exception {
        ApiSecurityFilter filter = new ApiSecurityFilter("segredo");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/portabilidade/operadoras");
        request.addHeader("X-API-Key", "segredo");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
        assertEquals(200, response.getStatus());
    }

    @Test
    void ignoresNonApiPathEvenWithoutKey() throws Exception {
        ApiSecurityFilter filter = new ApiSecurityFilter("segredo");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
    }

    @Test
    void rejectsOversizedJson() throws Exception {
        ApiSecurityFilter filter = new ApiSecurityFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/portabilidade/consultar");
        request.setContentType("application/json");
        request.setContent(new byte[1024 * 1024 + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> called.set(true));

        assertEquals(413, response.getStatus());
        assertFalse(called.get());
    }
}
