package com.example.platform;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/** Test-only decorator that simulates a commit acknowledgement lost after the database has committed. */
final class CommitAcknowledgementFaultTransactionManager implements PlatformTransactionManager {
    private final PlatformTransactionManager delegate;
    private final AtomicBoolean armed = new AtomicBoolean();
    private volatile BooleanSupplier shouldLoseAcknowledgement = () -> false;

    CommitAcknowledgementFaultTransactionManager(PlatformTransactionManager delegate) {
        this.delegate = delegate;
    }

    void arm(BooleanSupplier condition) {
        shouldLoseAcknowledgement = condition;
        armed.set(true);
    }

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
        return delegate.getTransaction(definition);
    }

    @Override
    public void commit(TransactionStatus status) {
        delegate.commit(status);
        if (status.isNewTransaction() && armed.get() && shouldLoseAcknowledgement.getAsBoolean()
                && armed.compareAndSet(true, false)) {
            throw new IllegalStateException("injected lost commit acknowledgement after database commit");
        }
    }

    @Override
    public void rollback(TransactionStatus status) {
        delegate.rollback(status);
    }
}
