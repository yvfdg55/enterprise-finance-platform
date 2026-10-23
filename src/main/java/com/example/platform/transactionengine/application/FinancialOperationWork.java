package com.example.platform.transactionengine.application;

/**
 * Internal extension point for future operation-specific local work. Implementations must use REQUIRED local
 * transactions and may call ledger/balance services, but must not perform external network calls. External work is
 * outside the database transaction and requires a separately designed outbox/inbox protocol.
 */
@FunctionalInterface
public interface FinancialOperationWork {
    FinancialOperationResult execute(FinancialOperationContext context);
}
