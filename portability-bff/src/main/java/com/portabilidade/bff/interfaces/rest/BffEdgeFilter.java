package com.portabilidade.bff.interfaces.rest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Rate limit simples por IP (janela fixa de 1 minuto) e headers de segurança.
 *
 * <p>Suficiente para uma instância. Em múltiplas réplicas, troque por
 * Bucket4j/Redis (Fase 2) para compartilhar o contador.</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class BffEdgeFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(BffEdgeFilter.class);
    private static final int MAX_TRACKED_IPS = 10_000;

    private final int limitPerMinute;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public BffEdgeFilter(@Value("${bff.rate-limit.requests-per-minute:120}") int limitPerMinute) {
        this.limitPerMinute = Math.max(0, limitPerMinute);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        exchange.getResponse().getHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponse().getHeaders().set("X-Frame-Options", "DENY");
        exchange.getResponse().getHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponse().getHeaders().set("Permissions-Policy", "geolocation=(), microphone=(), camera=()");

        String path = exchange.getRequest().getURI().getPath();
        long start = System.nanoTime();
        if (limitPerMinute == 0 || path.startsWith("/actuator/")) {
            return logAccess(exchange, start, chain.filter(exchange));
        }

        String ip = clientIp(exchange);
        long minute = System.currentTimeMillis() / 60_000;
        Window window = windows.compute(ip, (key, current) ->
                current == null || current.minute != minute
                        ? new Window(minute)
                        : current);
        int used = window.count.incrementAndGet();
        int remaining = Math.max(0, limitPerMinute - used);

        exchange.getResponse().getHeaders().set("X-RateLimit-Limit", String.valueOf(limitPerMinute));
        exchange.getResponse().getHeaders().set("X-RateLimit-Remaining", String.valueOf(remaining));

        if (used > limitPerMinute) {
            exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
            exchange.getResponse().getHeaders().set("Retry-After", "60");
            exchange.getResponse().getHeaders().set("Content-Type", "application/problem+json");
            byte[] body = problem(exchange, used);
            return logAccess(exchange, start, exchange.getResponse().writeWith(Mono.just(
                    exchange.getResponse().bufferFactory().wrap(body))));
        }

        if (windows.size() > MAX_TRACKED_IPS) {
            windows.entrySet().removeIf(e -> e.getValue().minute < minute);
        }
        return logAccess(exchange, start, chain.filter(exchange));
    }

    /** Auditoria de acesso sem PII: método, path, status e duração. */
    private static Mono<Void> logAccess(ServerWebExchange exchange, long start, Mono<Void> result) {
        return result.doFinally(signal -> {
            Object correlation = exchange.getAttribute(CorrelationIdWebFilter.ATTRIBUTE);
            long durationMs = (System.nanoTime() - start) / 1_000_000;
            log.info("{} {} status={} durationMs={} correlation={}",
                    exchange.getRequest().getMethod(),
                    exchange.getRequest().getURI().getPath(),
                    exchange.getResponse().getStatusCode(),
                    durationMs,
                    correlation);
        });
    }

    private static String clientIp(ServerWebExchange exchange) {
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    private byte[] problem(ServerWebExchange exchange, int used) {
        Object correlation = exchange.getAttribute(CorrelationIdWebFilter.ATTRIBUTE);
        String json = """
                {"type":"https://portabilidade.errors/rate-limit","title":"Muitas requisicoes",\
                "status":429,"detail":"limite de %d requisicoes por minuto excedido (usadas: %d)",\
                "correlationId":"%s"}""".formatted(limitPerMinute, used, correlation);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static final class Window {
        private final long minute;
        private final AtomicInteger count = new AtomicInteger();

        private Window(long minute) {
            this.minute = minute;
        }
    }
}
