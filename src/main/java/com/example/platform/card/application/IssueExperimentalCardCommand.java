package com.example.platform.card.application;

import java.util.UUID;

public record IssueExperimentalCardCommand(
        UUID customerAccountId,
        String cardType,
        String currencyCode,
        String idempotencyKey) {
}
