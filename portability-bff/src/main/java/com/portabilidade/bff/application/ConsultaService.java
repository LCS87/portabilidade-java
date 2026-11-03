package com.portabilidade.bff.application;

import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Use case da tela de consulta: deduplica, limita a 100 por chamada da API,
 * faz chunking transparente e formata para a UI (mascara LGPD + badge de fonte).
 */
@Service
public class ConsultaService {

    static final int MAX_NUMEROS = 500;
    private static final int API_CHUNK = 100; // limite sync da API core (Fase 2)

    private final ApiClientPort api;

    public ConsultaService(ApiClientPort api) {
        this.api = api;
    }

    public Mono<Map<String, Object>> consultar(List<String> numeros) {
        if (numeros == null || numeros.isEmpty()) {
            return Mono.error(new IllegalArgumentException("informe ao menos um numero"));
        }
        List<String> clean = numeros.stream()
                .filter(n -> n != null && !n.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        if (clean.isEmpty()) {
            return Mono.error(new IllegalArgumentException("informe ao menos um numero valido"));
        }
        if (clean.size() > MAX_NUMEROS) {
            return Mono.error(new IllegalArgumentException(
                    "limite de " + MAX_NUMEROS + " numeros por consulta no BFF"));
        }
        List<Mono<Map<String, Object>>> chunks = new ArrayList<>();
        for (int i = 0; i < clean.size(); i += API_CHUNK) {
            chunks.add(api.consultar(clean.subList(i, Math.min(i + API_CHUNK, clean.size()))));
        }
        return Mono.zip(chunks, arrays -> {
            List<Map<String, Object>> itens = new ArrayList<>();
            long encontradas = 0;
            for (Object a : arrays) {
                @SuppressWarnings("unchecked")
                Map<String, Object> resp = (Map<String, Object>) a;
                Object raw = resp.get("itens");
                if (!(raw instanceof List<?> list)) continue;
                for (Object o : list) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> item = (Map<String, Object>) o;
                    Map<String, Object> ui = new LinkedHashMap<>();
                    String numero = maskPhone((String) item.get("numero"));
                    ui.put("numero", numero);
                    ui.put("canonical", maskPhone((String) item.get("canonical")));
                    String op = (String) item.get("operadora");
                    ui.put("operadora", op);
                    ui.put("fonte", item.get("fonte"));
                    ui.put("mascarado", numero);
                    boolean hit = op != null && !op.isBlank();
                    if (hit) encontradas++;
                    ui.put("encontrada", hit);
                    itens.add(ui);
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", itens.size());
            out.put("encontradas", encontradas);
            out.put("itens", itens);
            return out;
        });
    }

    /**
     * LGPD: a API core já devolve o telefone mascarado; esta segunda camada
     * protege o BFF caso um dia a API mude o contrato.
     */
    static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String t = phone.trim();
        if (t.indexOf('*') >= 0) return t;
        String digits = t.replaceAll("\\D", "");
        if (digits.startsWith("55") && (digits.length() == 12 || digits.length() == 13)) {
            digits = digits.substring(2);
        }
        if (digits.length() < 4) return "****";
        String suffix = digits.substring(digits.length() - 4);
        if (digits.startsWith("0800")) return "0800 ****-" + suffix;
        if (digits.length() == 11) return "(" + digits.substring(0, 2) + ") *****-" + suffix;
        if (digits.length() == 10) return "(" + digits.substring(0, 2) + ") ****-" + suffix;
        return "****-" + suffix;
    }
}
