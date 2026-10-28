package com.example.platform.deposit.application;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityUserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class TermDepositMaturitySchedulerTests {
    @Test
    void schedulerSettlesConfiguredBatchWithConfiguredActor() {
        TermDepositService deposits = Mockito.mock(TermDepositService.class);
        IdentityUserRepository users = Mockito.mock(IdentityUserRepository.class);
        UUID actorId = UUID.randomUUID();
        when(users.existsByIdAndStatus(actorId, IdentityUserStatus.ACTIVE)).thenReturn(true);
        new TermDepositMaturityScheduler(deposits, actorId.toString(), 10, users).settleDueDeposits();
        verify(deposits).settleDueDeposits(actorId, 10);
    }

    @Test
    void schedulerRejectsMissingActor() {
        assertThrows(IllegalArgumentException.class,
                () -> new TermDepositMaturityScheduler(Mockito.mock(TermDepositService.class), "", 10,
                        Mockito.mock(IdentityUserRepository.class)));
    }

    @Test
    void schedulerRejectsInactiveActorBeforeSettlement() {
        TermDepositService deposits = Mockito.mock(TermDepositService.class);
        IdentityUserRepository users = Mockito.mock(IdentityUserRepository.class);
        UUID actorId = UUID.randomUUID();
        when(users.existsByIdAndStatus(actorId, IdentityUserStatus.ACTIVE)).thenReturn(false);

        assertThrows(IllegalStateException.class,
                () -> new TermDepositMaturityScheduler(deposits, actorId.toString(), 10, users)
                        .settleDueDeposits());
        verify(deposits, never()).settleDueDeposits(actorId, 10);
    }
}
