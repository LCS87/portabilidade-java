package com.portabilidade.service;

/**
 * Mascara números de telefone para exibição em respostas públicas e para logs
 * de auditoria (LGPD), preservando apenas a parte não sensível.
 */
public final class PhoneMasker {

    private PhoneMasker() {
    }

    /**
     * Mascara telefones para exibição em respostas públicas: preserva DDD e os
     * quatro últimos dígitos, ocultando o restante.
     */
    public static String mask(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String trimmed = phone.trim();
        if (trimmed.indexOf('*') >= 0) {
            return trimmed;
        }
        String digits = trimmed.replaceAll("\\D", "");
        if (digits.startsWith("55") && (digits.length() == 12 || digits.length() == 13)) {
            digits = digits.substring(2);
        }
        if (digits.length() < 4) {
            return "****";
        }
        String suffix = digits.substring(digits.length() - 4);
        if (digits.startsWith("0800")) {
            return "0800 ****-" + suffix;
        }
        if (digits.length() == 11) {
            return "(" + digits.substring(0, 2) + ") *****-" + suffix;
        }
        if (digits.length() == 10) {
            return "(" + digits.substring(0, 2) + ") ****-" + suffix;
        }
        return "****-" + suffix;
    }

    /**
     * Mascara números para logs e auditoria: mantém os 4 primeiros e os 2 últimos
     * dígitos e oculta o restante. Entradas nulas, vazias ou sem dígitos retornam "***".
     */
    public static String maskForLog(String raw) {
        if (raw == null || raw.isBlank()) {
            return "***";
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return "***";
        }
        int len = digits.length();
        if (len <= 4) {
            return "*".repeat(len);
        }
        if (len <= 6) {
            return digits.substring(0, 2) + "***";
        }
        return digits.substring(0, 4) + "***" + digits.substring(len - 2);
    }
}
