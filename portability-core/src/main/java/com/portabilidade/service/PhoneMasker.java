package com.portabilidade.service;

/**
 * Mascara telefones em respostas públicas (LGPD): preserva DDD e os quatro
 * últimos dígitos, ocultando o restante.
 */
public final class PhoneMasker {

    private PhoneMasker() {
    }

    public static String mask(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String trimmed = phone.trim();
        // Já mascarado (ou formato não numérico): não mascara duas vezes.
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
}
