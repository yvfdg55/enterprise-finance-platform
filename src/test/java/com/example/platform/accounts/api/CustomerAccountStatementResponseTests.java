package com.example.platform.accounts.api;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.platform.accounts.application.CustomerAccountStatementPage;
import com.example.platform.accounts.domain.CustomerAccountStatementEntry;
import org.junit.jupiter.api.Test;

class CustomerAccountStatementResponseTests {
    @Test
    void marksNextPageWhenConsumedEntriesAreBelowTotal() {
        var entry = entry();
        var page = new CustomerAccountStatementPage(List.of(entry), 3, 0, 1, null, null,
                BigDecimal.ZERO, BigDecimal.ONE);

        assertTrue(CustomerAccountStatementResponse.from(page).hasNext());
    }

    @Test
    void doesNotExposeNextPageAfterLastEntry() {
        var entry = entry();
        var page = new CustomerAccountStatementPage(List.of(entry), 2, 1, 1, null, null,
                BigDecimal.ONE, BigDecimal.TWO);

        assertFalse(CustomerAccountStatementResponse.from(page).hasNext());
    }

    private CustomerAccountStatementEntry entry() {
        return new CustomerAccountStatementEntry(UUID.randomUUID(), UUID.randomUUID(), null, "USD",
                "CREDIT", BigDecimal.ONE, Instant.now(), "POSTED", "CUSTOMER_ACCOUNT", "TEST", null);
    }
}
