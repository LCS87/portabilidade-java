package com.portabilidade.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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
}
