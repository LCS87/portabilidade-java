package com.portabilidade.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhoneMaskerTest {

    @Test
    void masksMobilePreservingDddAndLastFour() {
        assertEquals("(11) *****-9999", PhoneMasker.mask("+55 (11) 99999-9999"));
    }

    @Test
    void masksLandline() {
        assertEquals("(11) ****-4321", PhoneMasker.mask("1134564321"));
    }

    @Test
    void masksShortOrServiceNumber() {
        assertEquals("0800 ****-1234", PhoneMasker.mask("0800 123 1234"));
        assertEquals("****", PhoneMasker.mask("12"));
    }

    @Test
    void doesNotMaskTwice() {
        assertEquals("(11) *****-9999", PhoneMasker.mask("(11) *****-9999"));
    }

    @Test
    void nullAndBlankReturnNull() {
        assertNull(PhoneMasker.mask(null));
        assertNull(PhoneMasker.mask("  "));
    }

    @Test
    void logMaskKeepsDddAndLastDigits() {
        String masked = PhoneMasker.maskForLog("11999998888");
        assertEquals("1199***88", masked);
        assertFalse(masked.contains("99998"), "meio do numero deve estar mascarado");
    }

    @Test
    void logMaskUsesOnlyDigits() {
        assertEquals(PhoneMasker.maskForLog("1133334444"), PhoneMasker.maskForLog("(11) 3333-4444"));
        assertTrue(PhoneMasker.maskForLog("+55 11 99999-8888").contains("***"));
    }

    @Test
    void logMaskFullyMasksShortNumbers() {
        assertEquals("****", PhoneMasker.maskForLog("1234"));
        assertEquals("12***", PhoneMasker.maskForLog("123456"));
    }

    @Test
    void logMaskHandlesNullBlankAndNonNumeric() {
        assertEquals("***", PhoneMasker.maskForLog(null));
        assertEquals("***", PhoneMasker.maskForLog("   "));
        assertEquals("***", PhoneMasker.maskForLog("abc"));
    }
}
