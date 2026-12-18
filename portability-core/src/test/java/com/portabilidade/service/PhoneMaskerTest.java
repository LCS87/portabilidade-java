package com.portabilidade.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fase 4 / LGPD: mascaramento de dados pessoais para logs/auditoria. */
class PhoneMaskerTest {

    @Test
    void masksMiddleOfCellularKeepingDddAndLastDigits() {
        String masked = PhoneMasker.mask("11999998888");
        assertEquals("1199***88", masked);
        assertFalse(masked.contains("99998"), "meio do numero deve estar mascarado");
    }

    @Test
    void masksFormattedNumberUsingOnlyDigits() {
        assertEquals(PhoneMasker.mask("1133334444"), PhoneMasker.mask("(11) 3333-4444"));
        assertTrue(PhoneMasker.mask("+55 11 99999-8888").contains("***"));
    }

    @Test
    void fullyMasksShortNumbers() {
        assertEquals("****", PhoneMasker.mask("1234"));
        assertEquals("12***", PhoneMasker.mask("123456"));
    }

    @Test
    void handlesNullBlankAndNonNumeric() {
        assertEquals("***", PhoneMasker.mask(null));
        assertEquals("***", PhoneMasker.mask("   "));
        assertEquals("***", PhoneMasker.mask("abc"));
    }
}
