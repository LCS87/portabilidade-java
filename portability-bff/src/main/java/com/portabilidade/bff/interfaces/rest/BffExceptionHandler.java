package com.portabilidade.bff.interfaces.rest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ServerWebExchange;

/**
 * Erros do BFF no mesmo formato RFC 7807 consumido pela UI.
 *
 * <p>Detalhes técnicos de falhas inesperadas ficam no log; a UI recebe uma
 * mensagem estável e o correlation id para suporte.</p>
 */
@RestControllerAdvice
public class BffExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(BffExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> badRequest(IllegalArgumentException ex,
                                                    ServerWebExchange exchange) {
        return response(HttpStatus.BAD_REQUEST, "Requisicao invalida", ex.getMessage(),
                "bad-request", exchange);
    }

    @ExceptionHandler(WebClientResponseException.class)
    public ResponseEntity<ProblemDetail> upstream(WebClientResponseException ex,
                                                  ServerWebExchange exchange) {
        HttpStatus status = ex.getStatusCode().is4xxClientError()
                ? HttpStatus.valueOf(ex.getStatusCode().value())
                : HttpStatus.BAD_GATEWAY;
        log.error("Falha na API core: status={} correlation={}", ex.getStatusCode(),
                correlationId(exchange), ex);
        String detail = status.is5xxServerError()
                ? "servico de portabilidade temporariamente indisponivel"
                : "requisicao rejeitada pelo servico de portabilidade";
        return response(status, "Falha na chamada a API", detail,
                "upstream", exchange);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> unexpected(Exception ex, ServerWebExchange exchange) {
        log.error("Erro inesperado no BFF correlation={}", correlationId(exchange), ex);
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "Erro interno",
                "erro interno ao processar a requisicao", "internal", exchange);
    }

    private static ResponseEntity<ProblemDetail> response(HttpStatus status, String title,
                                                          String detail, String type,
                                                          ServerWebExchange exchange) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status,
                detail == null || detail.isBlank() ? title : detail);
        pd.setTitle(title);
        pd.setType(java.net.URI.create("https://portabilidade.errors/" + type));
        String id = correlationId(exchange);
        if (id != null) {
            pd.setProperty("correlationId", id);
        }
        return ResponseEntity.status(status).body(pd);
    }

    private static String correlationId(ServerWebExchange exchange) {
        Object id = exchange.getAttribute(CorrelationIdWebFilter.ATTRIBUTE);
        return id == null ? null : id.toString();
    }
}
