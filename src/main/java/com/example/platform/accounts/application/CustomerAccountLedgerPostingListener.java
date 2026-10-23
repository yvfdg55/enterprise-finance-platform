package com.example.platform.accounts.application;

import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountLedgerMovementRecord;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.ledger.application.LedgerAccountPostingSnapshot;
import com.example.platform.ledger.application.LedgerEntryPostedEvent;
import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerLineSide;
import org.springframework.http.HttpStatus;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@Order(100)
public class CustomerAccountLedgerPostingListener {

    private final CustomerAccountRepository accounts;
    private final LedgerAccountPostingQueryService ledger;
    private final AuditEventService auditEvents;

    public CustomerAccountLedgerPostingListener(CustomerAccountRepository accounts,
            LedgerAccountPostingQueryService ledger,
            AuditEventService auditEvents) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.auditEvents = auditEvents;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onLedgerEntryPosted(LedgerEntryPostedEvent event) {
        if (event == null || event.entryId() == null) {
            return;
        }
        if ("CUSTOMER_ACCOUNT".equals(event.sourceCode())) {
            linkCustomerAccountPosting(event);
        } else if ("LEDGER_REVERSAL".equals(event.sourceCode()) && event.reversalOfEntryId() != null) {
            linkCustomerAccountReversal(event);
        }
    }

    private void linkCustomerAccountPosting(LedgerEntryPostedEvent event) {
        if (event.sourceId() == null || event.reversalOfEntryId() != null) {
            throw conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(event.sourceId(), true).orElseThrow(() ->
                conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid"));
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw conflict("CUSTOMER_ACCOUNT_NOT_ACTIVE", "error.accounts.not_active");
        }
        LedgerAccountPostingSnapshot snapshot = ledger.findAccountLine(
                event.entryId(), account.ledgerControlAccountId()).orElseThrow(() ->
                conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid"));
        if (snapshot.status() != LedgerEntryStatus.POSTED
                || !"CUSTOMER_ACCOUNT".equals(snapshot.sourceCode())
                || !account.accountId().equals(snapshot.sourceId())
                || snapshot.reversalOfEntryId() != null
                || !account.baseCurrency().equals(snapshot.currencyCode())
                || !account.ledgerControlAccountId().equals(snapshot.ledgerAccountId())
                || snapshot.matchingLineCount() != 1 || snapshot.amount() == null
                || snapshot.amount().signum() <= 0) {
            throw conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid");
        }
        recordMovement(account, snapshot, null, snapshot.side());
    }

    private void linkCustomerAccountReversal(LedgerEntryPostedEvent event) {
        var original = accounts.findMovementByLedgerEntry(event.reversalOfEntryId());
        if (original.isEmpty()) {
            return; // Reversal belongs to a ledger entry outside the customer-account subledger.
        }
        CustomerAccountLedgerMovementRecord originalMovement = original.get();
        CustomerAccountRecord account = accounts.findAccount(originalMovement.accountId(), true).orElseThrow(() ->
                conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid"));
        LedgerAccountPostingSnapshot snapshot = ledger.findAccountLine(
                event.entryId(), account.ledgerControlAccountId()).orElseThrow(() ->
                conflict("CUSTOMER_ACCOUNT_LEDGER_LINK_INVALID", "error.accounts.ledger_link_invalid"));
        LedgerLineSide originalSide = LedgerLineSide.valueOf(originalMovement.side());
        LedgerLineSide expectedSide = originalSide == LedgerLineSide.DEBIT
                ? LedgerLineSide.CREDIT : LedgerLineSide.DEBIT;
        if (snapshot.status() != LedgerEntryStatus.POSTED
                || !"LEDGER_REVERSAL".equals(snapshot.sourceCode())
                || !event.reversalOfEntryId().equals(snapshot.sourceId())
                || !event.reversalOfEntryId().equals(snapshot.reversalOfEntryId())
                || !account.baseCurrency().equals(snapshot.currencyCode())
                || !account.ledgerControlAccountId().equals(snapshot.ledgerAccountId())
                || snapshot.matchingLineCount() != 1 || snapshot.side() != expectedSide
                || snapshot.amount().compareTo(originalMovement.amount()) != 0
                || account.status() == CustomerAccountStatus.CLOSED) {
            throw conflict("CUSTOMER_ACCOUNT_LEDGER_REVERSAL_INVALID", "error.accounts.ledger_reversal_invalid");
        }
        recordMovement(account, snapshot, originalMovement.movementId(), expectedSide);
    }

    private void recordMovement(CustomerAccountRecord account, LedgerAccountPostingSnapshot snapshot,
            UUID reversalOfMovementId, LedgerLineSide side) {
        CustomerAccountLedgerMovementRecord movement = new CustomerAccountLedgerMovementRecord(
                UUID.randomUUID(), account.accountId(), snapshot.entryId(), reversalOfMovementId,
                snapshot.currencyCode(), side.name(), snapshot.amount());
        accounts.insertMovement(movement);
        var subledger = ledger.customerSubledgersTotal(account.ledgerControlAccountId(), account.baseCurrency());
        var generalLedger = ledger.generalLedgerBalance(account.ledgerControlAccountId(), account.baseCurrency());
        if (subledger.compareTo(generalLedger) != 0) {
            throw conflict("CUSTOMER_ACCOUNT_RECONCILIATION_FAILED", "error.accounts.reconciliation_failed");
        }
        if (snapshot.postedByUserId() != null) {
            String eventType = reversalOfMovementId == null
                    ? "ACCOUNT.LEDGER_MOVEMENT_LINKED" : "ACCOUNT.LEDGER_REVERSAL_LINKED";
            auditEvents.record(AuditEventDraft.user(snapshot.postedByUserId(), eventType, "ACCOUNTS",
                    snapshot.entryId(), "CUSTOMER_ACCOUNT", account.accountId(), snapshot.entryId(),
                    null, "LINKED", AuditOutcome.SUCCESS,
                    reversalOfMovementId == null ? "LEDGER_POSTED" : "LEDGER_REVERSED",
                    "SUBLEDGER_MOVEMENT_LINKED"));
        }
    }

    private CustomerAccountException conflict(String code, String key) {
        return new CustomerAccountException(HttpStatus.CONFLICT, code, key);
    }
}
