package com.portabilidade.bff.interfaces.rest;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BffEdgeFilterTest {

    private static MockServerWebExchange exchange(String ip) {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/bff/v1/consulta")
                .remoteAddress(new InetSocketAddress(ip, 12345))
                .build());
    }

    private static final WebFilterChain CHAIN = exchange -> {
        exchange.getResponse().setStatusCode(HttpStatus.OK);
        return Mono.empty();
    };

    @Test
    void rateLimitsPerIp() {
        BffEdgeFilter filter = new BffEdgeFilter(2);

        MockServerWebExchange first = exchange("10.0.0.1");
        MockServerWebExchange second = exchange("10.0.0.1");
        MockServerWebExchange third = exchange("10.0.0.1");

        filter.filter(first, CHAIN).block();
        filter.filter(second, CHAIN).block();
        filter.filter(third, CHAIN).block();

        assertEquals(HttpStatus.OK, first.getResponse().getStatusCode());
        assertEquals(HttpStatus.OK, second.getResponse().getStatusCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, third.getResponse().getStatusCode());
        assertEquals("0", third.getResponse().getHeaders().getFirst("X-RateLimit-Remaining"));
    }

    @Test
    void differentIpsHaveIndependentWindows() {
        BffEdgeFilter filter = new BffEdgeFilter(1);

        MockServerWebExchange a1 = exchange("10.0.0.1");
        MockServerWebExchange a2 = exchange("10.0.0.1");
        MockServerWebExchange b1 = exchange("10.0.0.2");

        filter.filter(a1, CHAIN).block();
        filter.filter(a2, CHAIN).block();
        filter.filter(b1, CHAIN).block();

        assertEquals(HttpStatus.OK, a1.getResponse().getStatusCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, a2.getResponse().getStatusCode());
        assertEquals(HttpStatus.OK, b1.getResponse().getStatusCode());
    }

    @Test
    void zeroLimitDisablesRateLimit() {
        BffEdgeFilter filter = new BffEdgeFilter(0);
        MockServerWebExchange exchange = exchange("10.0.0.1");

        filter.filter(exchange, CHAIN).block();

        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
    }
}
