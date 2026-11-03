package com.portabilidade.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.stream.Collectors;

/**
 * Erros padronizados em RFC 7807 (ProblemDetails).
 *
 * <p>Mensagens de exceções inesperadas nunca vão para o cliente: o detalhe
 * técnico fica no log (com correlation id) e a resposta é genérica.</p>
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleErrorResponseException(
            org.springframework.web.ErrorResponseException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ProblemDetail pd = ex.getBody();
        pd.setType(java.net.URI.create("https://portabilidade.errors/" + status.value()));
        if (status.is5xxServerError()) {
            log.error("Erro HTTP {} na requisicao {}", status.value(), correlationId(request), ex);
            pd.setDetail("erro interno ao processar a requisicao");
        }
        addCorrelationId(pd, request);
        return new ResponseEntity<>(pd, headers, status);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(this::formatFieldError)
                .collect(Collectors.joining("; "));
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
        pd.setTitle("Requisicao invalida");
        pd.setType(java.net.URI.create("https://portabilidade.errors/validation"));
        addCorrelationId(pd, request);
        return new ResponseEntity<>(pd, headers, status);
    }

    private String formatFieldError(FieldError fe) {
        return fe.getField() + ": " + fe.getDefaultMessage();
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE,
                "arquivo enviado excede o limite configurado");
        pd.setTitle("Payload muito grande");
        pd.setType(java.net.URI.create("https://portabilidade.errors/payload-too-large"));
        addCorrelationId(pd, request);
        return new ResponseEntity<>(pd, headers, status);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        pd.setTitle("Requisicao invalida");
        pd.setType(java.net.URI.create("https://portabilidade.errors/bad-request"));
        addCorrelationId(pd, request);
        return pd;
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleIllegalState(IllegalStateException ex, HttpServletRequest request) {
        log.error("Recurso indisponivel na requisicao {}", correlationId(request), ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "recurso de consulta temporariamente indisponivel");
        pd.setTitle("Servico indisponivel");
        pd.setType(java.net.URI.create("https://portabilidade.errors/unavailable"));
        addCorrelationId(pd, request);
        return pd;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Erro inesperado na requisicao {}", correlationId(request), ex);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "erro interno ao processar a requisicao");
        pd.setTitle("Erro interno");
        pd.setType(java.net.URI.create("https://portabilidade.errors/internal"));
        addCorrelationId(pd, request);
        return pd;
    }

    private static void addCorrelationId(ProblemDetail pd, WebRequest request) {
        Object id = request.getAttribute(CorrelationIdFilter.ATTRIBUTE, WebRequest.SCOPE_REQUEST);
        if (id != null) {
            pd.setProperty("correlationId", id.toString());
        }
    }

    private static void addCorrelationId(ProblemDetail pd, HttpServletRequest request) {
        Object id = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        if (id != null) {
            pd.setProperty("correlationId", id.toString());
        }
    }

    private static String correlationId(WebRequest request) {
        Object id = request.getAttribute(CorrelationIdFilter.ATTRIBUTE, WebRequest.SCOPE_REQUEST);
        return id == null ? "-" : id.toString();
    }

    private static String correlationId(HttpServletRequest request) {
        Object id = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return id == null ? "-" : id.toString();
    }
}
