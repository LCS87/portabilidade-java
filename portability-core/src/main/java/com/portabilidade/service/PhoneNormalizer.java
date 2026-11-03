package com.portabilidade.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Normaliza números de telefone brasileiros para o formato canônico usado na base de portabilidade.
 *
 * A base de portabilidade armazena os números EXATAMENTE como foram cadastrados:
 *   - Celulares: 11 dígitos (DDD + 9 + 8 dígitos)
 *   - Fixos:     10 dígitos (DDD + 8 dígitos)
 *   - 0800:      10 ou 11 dígitos (número de serviço, não vai para a base BIGINT)
 *
 * Por isso NÃO inserimos o "9" automaticamente em números de 10 dígitos: isso
 * transformaria um fixo válido em um celular inexistente e destruiria a correspondência.
 *
 * Regras aplicadas:
 * 1. Remove todos os caracteres não-numéricos.
 * 2. Remove DDI "55" se presente e o resto ficar com 10 ou 11 dígitos.
 * 3. Aceita 10 ou 11 dígitos com DDD válido (11..99); não força o 9.
 * 4. 0800 é preservado como serviço (String), mas {@link #normalize(String)}
 *    retorna null porque a base DuckDB usa BIGINT e perderia o zero à esquerda.
 */
public class PhoneNormalizer {

    private static final Logger log = LoggerFactory.getLogger(PhoneNormalizer.class);

    /**
     * Normaliza o número bruto e retorna como Long, ou null se inválido/serviço.
     *
     * @param raw número bruto (pode conter +, -, espaços, parênteses)
     * @return Long com 10 ou 11 dígitos, ou null
     */
    public Long normalize(String raw) {
        String digits = getCleanDigits(raw);
        if (digits == null || isServiceNumber(digits)) {
            return null;
        }
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            log.debug("Falha ao converter dígitos '{}' para Long: {}", digits, e.getMessage());
            return null;
        }
    }

    /**
     * Retorna a string limpa com 10/11 dígitos (forma canônica), 0800 preservado,
     * ou null se inválido.
     *
     * @param raw número bruto
     * @return String canônica, ou null
     */
    public String getCleanDigits(String raw) {
        if (raw == null || raw.isBlank()) return null;

        // Remove tudo que não for dígito
        String digits = raw.replaceAll("[^0-9]", "");

        if (digits.isEmpty()) return null;

        // Remove DDI 55 se o resto ficar com 10 ou 11 dígitos (válido para a base)
        if (digits.startsWith("55") && digits.length() >= 12 && digits.length() <= 13) {
            digits = digits.substring(2);
        }

        // 0800: serviço, preserva o zero à esquerda (não consulta BIGINT)
        if (digits.startsWith("0800") && (digits.length() == 10 || digits.length() == 11)) {
            return digits;
        }

        // Aceita 10 (fixo) ou 11 (celular) dígitos com DDD brasileiro válido.
        if ((digits.length() == 10 || digits.length() == 11) && hasValidDdd(digits)) {
            return digits;
        }

        log.debug("Número '{}' resultou em '{}' dígitos após normalização — ignorado", raw, digits.length());
        return null;
    }

    /** 0800 é um número de serviço, não um assinante da base de portabilidade. */
    public boolean isServiceNumber(String cleanDigits) {
        return cleanDigits != null && cleanDigits.startsWith("0800");
    }

    private static boolean hasValidDdd(String digits) {
        int ddd = Integer.parseInt(digits.substring(0, 2));
        return ddd >= 11 && ddd <= 99;
    }
}
