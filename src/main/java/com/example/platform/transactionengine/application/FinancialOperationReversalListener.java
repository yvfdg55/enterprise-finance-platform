package com.example.platform.transactionengine.application;

import java.time.Instant;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.application.LedgerEntryPostedEvent;
import com.example.platform.transactionengine.domain.FinancialOperationStatus;
import com.example.platform.transactionengine.persistence.FinancialOperationRepository;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class FinancialOperationReversalListener {

    private final FinancialOperationRepository operations;
    private final AuditEventService auditEvents;

    public FinancialOperationReversalListener(FinancialOperationRepository operations, AuditEventService auditEvents) {
        this.operations = operations;
        this.auditEvents = auditEvents;
    }

    /** Runs after ledger/accounts/balance listeners but before the reversal transaction commits. */
    @Order(300)
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void onLedgerEntryPosted(LedgerEntryPostedEvent event) {
        if (event == null || !"LEDGER_REVERSAL".equals(event.sourceCode()) || event.reversalOfEntryId() == null) {
            return;
        }
        var operation = operations.findByLedgerEntryForUpdate(event.reversalOfEntryId());
        if (operation.isEmpty() || operation.get().status() != FinancialOperationStatus.COMPLETED) {
            return;
        }
        var current = operation.get();
        if (operations.markReversed(current.operationId(), event.entryId()) != 1) {
            throw new IllegalStateException("A financial operation reversal could not be linked");
        }
        auditEvents.record(AuditEventDraft.currentUser("TRANSACTION_OPERATION.REVERSED", "TRANSACTION_ENGINE",
                current.operationId(), "FINANCIAL_OPERATION", current.operationId(), event.entryId(),
                FinancialOperationStatus.COMPLETED.name(), FinancialOperationStatus.REVERSED.name(),
                AuditOutcome.SUCCESS, "LEDGER_REVERSAL_POSTED", "OPERATION_REVERSED"));
    }
}
