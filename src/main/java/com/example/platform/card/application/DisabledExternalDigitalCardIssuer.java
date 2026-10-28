package com.example.platform.card.application;

import java.util.UUID;

import com.example.platform.card.domain.ExperimentalCardException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Explicit external mode guard. A real issuer requires an approved provider integration. */
@Component
@ConditionalOnProperty(name = "card.issuance.mode", havingValue = "external")
public class DisabledExternalDigitalCardIssuer implements DigitalCardIssuer {
    @Override
    public IssuedDigitalCard issue(UUID cardId, String currencyCode) {
        throw new ExperimentalCardException(HttpStatus.SERVICE_UNAVAILABLE, "CARD_ISSUER_UNAVAILABLE",
                "error.card.issuer_unavailable");
    }
}
