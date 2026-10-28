package com.example.platform.deposit.application;

import java.util.UUID;

import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "term-deposit.maturity-scheduler.enabled", havingValue = "true")
public class TermDepositMaturityScheduler {
    private final TermDepositService deposits;
    private final UUID actorId;
    private final int batchSize;
    private final IdentityUserRepository users;

    public TermDepositMaturityScheduler(TermDepositService deposits,
            @Value("${term-deposit.maturity-scheduler.actor-id}") String actorId,
            @Value("${term-deposit.maturity-scheduler.batch-size:25}") int batchSize,
            IdentityUserRepository users) {
        this.deposits = deposits;
        this.actorId = parseActor(actorId);
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("term-deposit.maturity-scheduler.batch-size must be between 1 and 100");
        }
        this.batchSize = batchSize;
        this.users = users;
    }

    @Scheduled(fixedDelayString = "${term-deposit.maturity-scheduler.poll-interval:300000}")
    public void settleDueDeposits() {
        if (!users.existsByIdAndStatus(actorId, IdentityUserStatus.ACTIVE)) {
            throw new IllegalStateException(
                    "term-deposit.maturity-scheduler.actor-id must reference an active system identity");
        }
        deposits.settleDueDeposits(actorId, batchSize);
    }

    private UUID parseActor(String value) {
        try {
            return UUID.fromString(value);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException(
                    "term-deposit.maturity-scheduler.actor-id must reference an active system identity", exception);
        }
    }
}
