package com.example.platform.card.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

@Component
public class LocalDigitalCardIssuer implements DigitalCardIssuer {
    @Override
    public IssuedDigitalCard issue(UUID cardId, String currencyCode) {
        String compact = cardId.toString().replace("-", "").toUpperCase();
        return new IssuedDigitalCard("LOCAL_DIGITAL", "CARD-DIGITAL-" + compact, compact.substring(0, 4));
    }
}
