package com.portabilidade.infrastructure.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Proteções de borda da API: headers de segurança, limite de payload JSON e
 * API key opcional para chamadas serviço-a-serviço (BFF -> API).
 *
 * <p>Sem {@code API_KEY} configurada o filtro fica inativo (dev/test). Em
 * produção, defina a mesma chave no BFF ({@code BFF_API_KEY}) e na API
 * ({@code API_KEY}). Isso não substitui OAuth2/JWT de usuário final.</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiSecurityFilter extends OncePerRequestFilter {

    private static final long MAX_JSON_BYTES = 1024 * 1024;

    private final byte[] apiKey;

    public ApiSecurityFilter(@Value("${app.security.api-key:}") String apiKey) {
        this.apiKey = apiKey == null || apiKey.isBlank()
                ? null
                : apiKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Permissions-Policy", "geolocation=(), microphone=(), camera=()");

        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase().startsWith("application/json")
                && request.getContentLengthLong() > MAX_JSON_BYTES) {
            writeProblem(response, request, 413, "Payload muito grande",
                    "corpo JSON excede 1 MB");
            return;
        }

        if (apiKey != null) {
            String received = request.getHeader("X-API-Key");
            if (received == null || !constantTimeEquals(received.getBytes(StandardCharsets.UTF_8), apiKey)) {
                writeProblem(response, request, 401, "Nao autorizado",
                        "X-API-Key ausente ou invalida");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        return MessageDigest.isEqual(a, b);
    }

    private static void writeProblem(HttpServletResponse response, HttpServletRequest request,
                                     int status, String title, String detail) throws IOException {
        String correlation = String.valueOf(request.getAttribute(CorrelationIdFilter.ATTRIBUTE));
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("""
                {"type":"https://portabilidade.errors/http-%d","title":"%s","status":%d,\
                "detail":"%s","correlationId":"%s"}""".formatted(status, title, status, detail, correlation));
    }
}
