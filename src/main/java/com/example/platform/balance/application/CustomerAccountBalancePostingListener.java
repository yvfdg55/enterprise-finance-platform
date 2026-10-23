package com.example.platform.balance.application;

import java.util.UUID;

import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.ledger.application.LedgerEntryPostedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Serializes customer-account GL postings with reservations and enforces the configured balance floor. */
@Component
@Order(200)
public class CustomerAccountBalancePostingListener {

    private final CustomerAccountRepository accounts;
    private final CustomerAccountBalanceService balances;

    public CustomerAccountBalancePostingListener(CustomerAccountRepository accounts,
            CustomerAccountBalanceService balances) {
        this.accounts = accounts;
        this.balances = balances;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onLedgerEntryPosted(LedgerEntryPostedEvent event) {
        if (event == null || event.entryId() == null) {
            return;
        }
        UUID customerAccountId = null;
        if ("CUSTOMER_ACCOUNT".equals(event.sourceCode())) {
            customerAccountId = event.sourceId();
        } else if ("LEDGER_REVERSAL".equals(event.sourceCode()) && event.reversalOfEntryId() != null) {
            customerAccountId = accounts.findMovementByLedgerEntry(event.reversalOfEntryId())
                    .map(movement -> movement.accountId()).orElse(null);
        }
        if (customerAccountId != null) {
            balances.assertAvailableAfterPosting(customerAccountId);
        }
    }
}
