package com.example.platform.deposit.application;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class TermDepositMaturitySchedulerTests {
    @Test
    void schedulerSettlesConfiguredBatchWithConfiguredActor() {
        TermDepositService deposits = Mockito.mock(TermDepositService.class);
        UUID actorId = UUID.randomUUID();
        new TermDepositMaturityScheduler(deposits, actorId.toString(), 10).settleDueDeposits();
        verify(deposits).settleDueDeposits(actorId, 10);
    }

    @Test
    void schedulerRejectsMissingActor() {
        assertThrows(IllegalArgumentException.class,
                () -> new TermDepositMaturityScheduler(Mockito.mock(TermDepositService.class), "", 10));
    }
}
