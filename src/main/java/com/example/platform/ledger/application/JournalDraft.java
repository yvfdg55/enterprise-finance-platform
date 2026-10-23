package com.example.platform.ledger.application;

import java.util.List;
import java.util.UUID;

public record JournalDraft(
        String currencyCode,
        String sourceCode,
        UUID sourceId,
        String reasonCode,
        List<JournalLineDraft> lines) {

    public JournalDraft {
        lines = lines == null ? null : List.copyOf(lines);
    }
}
