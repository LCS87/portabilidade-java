package com.portabilidade.infrastructure.web;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fase 4 (PLANO_MELHORIAS): rate limiting por IP na API pública via Bucket4j.
 *
 * <p>Bucket por cliente-IP com reposição contínua (greedy): capacidade = burst,
 * refill = tokens/segundo. Ao exaurir, responde 429 RFC 7807 com Retry-After e
 * cabeçalhos X-RateLimit-*. Endpoints de actuator/swagger ficam fora do limite.</p>
 *
 * <p>Configurável por {@code app.ratelimit.enabled|capacity|refill-per-second}.
 * Buckets ociosos são coletados periodicamente para não crescer sem limite.</p>
 */
@Component
@ConditionalOnProperty(name = "app.ratelimit.enabled", havingValue = "true", matchIfMissing = true)
public class RateLimitFilter extends OncePerRequestFilter {

    private final long capacity;
    private final long refillPerSecond;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private volatile long lastSweepNanos = System.nanoTime();

    public RateLimitFilter(@Value("${app.ratelimit.capacity:60}") long capacity,
                           @Value("${app.ratelimit.refill-per-second:10}") long refillPerSecond) {
        this.capacity = Math.max(1, capacity);
        this.refillPerSecond = Math.max(1, refillPerSecond);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/v3/api-docs");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        sweepIfNeeded();
        Bucket bucket = buckets.computeIfAbsent(clientIp(request), k -> newBucket());

        if (bucket.tryConsume(1)) {
            chain.doFilter(request, response);
            return;
        }

        // Limite excedido: 429 + Retry-After (tempo p/ repor 1 token) + headers informativos
        long retryAfterSeconds = Math.max(1, (long) Math.ceil(1000.0 / refillPerSecond));
        response.setStatus(429);
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setHeader("X-RateLimit-Limit", String.valueOf(capacity));
        response.setHeader("X-RateLimit-Remaining", "0");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("""
                {"type":"about:blank","title":"Too Many Requests","status":429,\
                "detail":"Limite de requisicoes excedido. Tente novamente em %ds.",\
                "instance":"%s"}"""
                .formatted(retryAfterSeconds, request.getRequestURI()));
    }

    private Bucket newBucket() {
        Bandwidth limit = Bandwidth.builder()
                .capacity(capacity)
                .refillGreedy(capacity, Duration.ofSeconds(Math.max(1, capacity / refillPerSecond)))
                .build();
        return Bucket.builder().addLimit(limit).build();
    }

    /** IP do cliente respeitando X-Forwarded-For (proxy/LB) com fallback remoto. */
    static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    /** Coleta buckets ociosos a cada ~5 min para limitar memória sob varredura de IPs. */
    private void sweepIfNeeded() {
        long now = System.nanoTime();
        if (now - lastSweepNanos > Duration.ofMinutes(5).toNanos()) {
            lastSweepNanos = now;
            buckets.entrySet().removeIf(e -> e.getValue().getAvailableTokens() >= capacity);
        }
    }
}
