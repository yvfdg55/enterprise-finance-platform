package com.example.platform.card.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import com.example.platform.card.domain.ExperimentalCardException;
import org.junit.jupiter.api.Test;

class DisabledExternalDigitalCardIssuerTests {
    @Test
    void externalIssuerFailsClosedWithoutCreatingCardData() {
        var exception = assertThrows(ExperimentalCardException.class,
                () -> new DisabledExternalDigitalCardIssuer().issue(UUID.randomUUID(), "USD"));

        assertEquals("CARD_ISSUER_UNAVAILABLE", exception.code());
    }
}
