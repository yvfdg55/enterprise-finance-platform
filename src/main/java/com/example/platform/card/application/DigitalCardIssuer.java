package com.example.platform.card.application;

import java.util.UUID;

public interface DigitalCardIssuer {
    IssuedDigitalCard issue(UUID cardId, String currencyCode);

    record IssuedDigitalCard(String providerCode, String cardReference, String lastFour) {}
}
