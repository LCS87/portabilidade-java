package com.portabilidade.bff.interfaces.rest;

import com.portabilidade.bff.application.ConsultaService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

/** Endpoint da tela de consulta (orientado a tela — convenção BFF). */
@RestController
@RequestMapping("/bff/v1")
public class ConsultaController {

    private final ConsultaService consultaService;

    public ConsultaController(ConsultaService consultaService) {
        this.consultaService = consultaService;
    }

    public record ConsultaRequest(
            @NotEmpty(message = "informe ao menos um numero")
            @Size(max = 500, message = "maximo de 500 numeros por consulta")
            List<@NotBlank(message = "numero nao pode ser nulo ou vazio") String> numeros
    ) { }

    @PostMapping("/consulta")
    public Mono<Map<String, Object>> consultar(@Valid @RequestBody ConsultaRequest request) {
        return consultaService.consultar(request.numeros());
    }
}
