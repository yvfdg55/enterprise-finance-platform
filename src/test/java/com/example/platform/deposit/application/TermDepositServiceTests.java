package com.example.platform.deposit.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.deposit.domain.TermDepositException;
import com.example.platform.deposit.domain.TermDepositRecord;
import com.example.platform.deposit.domain.TermDepositStatus;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.deposit.persistence.TermDepositRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class TermDepositServiceTests {
    @Mock TermDepositRepository deposits;
    @Mock InterestRateRepository rates;
    @Mock CustomerAccountRepository accounts;
    @Mock PrivacyAuthorizationPolicy privacy;
    @Mock AuditEventService audit;
    @Mock com.example.platform.ledger.application.LedgerJournalService ledger;
    @Mock com.example.platform.balance.application.CustomerAccountBalanceService balances;
    @Mock TermDepositLiabilityAccountService liabilityAccounts;
    @Mock TermDepositInterestExpenseAccountService interestExpenseAccounts;
    @Mock com.example.platform.workflow.application.WorkflowService workflows;
    @Mock IdentityPrincipal actor;

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void termDepositDraftUsesConfiguredFixedRateAndIsIdempotent() {
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID rateId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(ownerId);
        authenticate("deposits:create:own");
        when(privacy.mayAccess(any(), eq("TERM_DEPOSIT"))).thenReturn(true);
        CustomerAccountRecord account = account(accountId, ownerId);
        when(accounts.findAccount(accountId, true)).thenReturn(Optional.of(account));
        InterestRateVersionRecord rate = new InterestRateVersionRecord(rateId, account.productId(), "USD", 1, "FIXED",
                new BigDecimal("0.05"), "ACTUAL_365", "DAILY", LocalDate.now().minusDays(1), null, java.util.List.of(),
                ownerId, Instant.now());
        when(rates.findById(rateId)).thenReturn(Optional.of(rate));
        TermDepositRecord[] stored = new TermDepositRecord[1];
        when(deposits.findByIdempotencyHash(any())).thenAnswer(invocation ->
                stored[0] == null ? Optional.empty() : Optional.of(stored[0]));
        when(deposits.insert(any())).thenAnswer(invocation -> { stored[0] = invocation.getArgument(0); return 1; });

        TermDepositService service = new TermDepositService(deposits, rates, accounts, privacy, audit, ledger, balances, liabilityAccounts, interestExpenseAccounts, workflows);
        OpenTermDepositCommand command = new OpenTermDepositCommand(accountId, rateId, new BigDecimal("1000.00"), 30,
                "deposit-key-1");
        TermDepositRecord first = service.open(command);
        TermDepositRecord second = service.open(command);

        assertSame(stored[0], second);
        assertEquals(first.depositId(), second.depositId());
        assertEquals("DRAFT", first.status().name());
        assertEquals(new BigDecimal("4.10958904"), service.projectedInterest(first));
    }

    @Test
    void termDepositRejectsTieredRateForThisFixedRateContract() {
        UUID ownerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID rateId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(ownerId);
        authenticate("deposits:create:own");
        when(privacy.mayAccess(any(), eq("TERM_DEPOSIT"))).thenReturn(true);
        CustomerAccountRecord account = account(accountId, ownerId);
        when(accounts.findAccount(accountId, true)).thenReturn(Optional.of(account));
        InterestRateVersionRecord rate = new InterestRateVersionRecord(rateId, account.productId(), "USD", 1, "TIERED",
                null, "ACTUAL_365", "DAILY", LocalDate.now().minusDays(1), null, java.util.List.of(), ownerId, Instant.now());
        when(rates.findById(rateId)).thenReturn(Optional.of(rate));

        assertThrows(TermDepositException.class, () -> new TermDepositService(deposits, rates, accounts, privacy, audit, ledger, balances, liabilityAccounts, interestExpenseAccounts, workflows)
                .open(new OpenTermDepositCommand(accountId, rateId, new BigDecimal("1000"), 30, "deposit-key-1")));
    }

    @Test
    void fundingReplayDoesNotRevealAnotherOwnersActiveDeposit() {
        UUID requesterId = UUID.randomUUID();
        UUID depositOwnerId = UUID.randomUUID();
        UUID depositId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(requesterId);
        authenticate("deposits:create:own");
        when(privacy.mayAccess(any(), eq("TERM_DEPOSIT"))).thenReturn(true);
        when(deposits.findById(depositId, true)).thenReturn(Optional.of(deposit(depositId, depositOwnerId,
                TermDepositStatus.ACTIVE)));

        TermDepositService service = new TermDepositService(deposits, rates, accounts, privacy, audit, ledger, balances,
                liabilityAccounts, interestExpenseAccounts, workflows);

        assertThrows(AccessDeniedException.class, () -> service.fund(depositId, "funding-replay-key"));
        verify(deposits).findById(depositId, true);
        verifyNoInteractions(ledger, balances, liabilityAccounts, audit);
    }

    @Test
    void maturedSettlementReplayDoesNotRevealAnotherOwnersDeposit() {
        UUID requesterId = UUID.randomUUID();
        UUID depositOwnerId = UUID.randomUUID();
        UUID depositId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(requesterId);
        authenticate("deposits:settle:own");
        when(privacy.mayAccess(any(), eq("TERM_DEPOSIT"))).thenReturn(true);
        when(deposits.findById(depositId, true)).thenReturn(Optional.of(deposit(depositId, depositOwnerId,
                TermDepositStatus.MATURED)));

        TermDepositService service = new TermDepositService(deposits, rates, accounts, privacy, audit, ledger, balances,
                liabilityAccounts, interestExpenseAccounts, workflows);

        assertThrows(AccessDeniedException.class, () -> service.mature(depositId, "maturity-replay-key"));
        verify(deposits).findById(depositId, true);
        verifyNoInteractions(ledger, balances, liabilityAccounts, interestExpenseAccounts, audit);
    }

    private TermDepositRecord deposit(UUID depositId, UUID ownerId, TermDepositStatus status) {
        LocalDate start = LocalDate.now().minusDays(31);
        return new TermDepositRecord(depositId, UUID.randomUUID(), ownerId, UUID.randomUUID(), new BigDecimal("1000.00"),
                new BigDecimal("0.05"), "ACTUAL_365", "USD", 30, start, start.plusDays(30), status,
                "a".repeat(64), "b".repeat(64), ownerId, Instant.now(), Instant.now());
    }

    private CustomerAccountRecord account(UUID accountId, UUID ownerId) {
        return new CustomerAccountRecord(accountId, "00000002", UUID.randomUUID(), ownerId, CustomerType.INDIVIDUAL,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "USD", UUID.randomUUID(),
                CustomerAccountStatus.ACTIVE, UUID.randomUUID(), UUID.randomUUID(), ownerId, Instant.now(), Instant.now());
    }

    private void authenticate(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null,
                java.util.List.of(new SimpleGrantedAuthority(authority))));
    }
}
