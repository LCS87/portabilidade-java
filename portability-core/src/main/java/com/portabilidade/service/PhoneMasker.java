package com.portabilidade.service;

/**
 * Fase 4 / E7 (LGPD): mascaramento de números de telefone para logs e auditoria.
 * Telefones são dados pessoais — nunca devem aparecer por extenso em logs estruturados.
 *
 * Regra: mantém DDD + 2 primeiros dígitos e os 2 últimos, mascara o meio.
 * Ex.: "11999998888" → "1199***88", "(11) 3333-4444" → "1133***44".
 */
public final class PhoneMasker {

    private PhoneMasker() {
    }

    /** Mascara um número bruto qualquer; entradas nulas/vazias retornam "***". */
    public static String mask(String raw) {
        if (raw == null || raw.isBlank()) {
            return "***";
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return "***";
        }
        int len = digits.length();
        // Números muito curtos: mascara tudo (não há como preservar prefixo+sufixo)
        if (len <= 4) {
            return "*".repeat(len);
        }
        if (len <= 6) {
            return digits.substring(0, 2) + "***";
        }
        return digits.substring(0, 4) + "***" + digits.substring(len - 2);
    }
}
