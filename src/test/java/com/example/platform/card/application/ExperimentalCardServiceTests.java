package com.example.platform.card.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.card.domain.ExperimentalCardException;
import com.example.platform.card.domain.ExperimentalCardRecord;
import com.example.platform.card.domain.ExperimentalCardStatus;
import com.example.platform.card.persistence.ExperimentalCardRepository;
import com.example.platform.customer.domain.CustomerType;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class ExperimentalCardServiceTests {
    @Mock ExperimentalCardRepository cards;
    @Mock DigitalCardIssuer issuer;
    @Mock CustomerAccountRepository accounts;
    @Mock PrivacyAuthorizationPolicy privacy;
    @Mock AuditEventService audit;
    @Mock IdentityPrincipal actor;

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void virtualCardIssueIsIdempotent() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(userId);
        authenticate("cards:issue:own");
        when(privacy.mayAccess(any(), eq("PAYMENT_CARD"))).thenReturn(true);
        CustomerAccountRecord account = account(accountId, userId);
        when(accounts.findAccount(accountId, true)).thenReturn(Optional.of(account));
        ExperimentalCardRecord[] stored = new ExperimentalCardRecord[1];
        when(cards.findByIdempotencyHash(any())).thenAnswer(invocation ->
                stored[0] == null ? Optional.empty() : Optional.of(stored[0]));
        when(cards.insert(any())).thenAnswer(invocation -> { stored[0] = invocation.getArgument(0); return 1; });
        when(cards.insertLifecycleEvent(any(), any(), any(), any(), any())).thenReturn(1);
        when(issuer.issue(any(), eq("USD"))).thenReturn(
                new DigitalCardIssuer.IssuedDigitalCard("LOCAL_DIGITAL", "CARD-DIGITAL-TEST", "1234"));

        ExperimentalCardService service = new ExperimentalCardService(cards, issuer, accounts, privacy, audit);
        IssueExperimentalCardCommand command = new IssueExperimentalCardCommand(accountId, "DIGITAL", "USD", "card-key-1");
        ExperimentalCardRecord first = service.issue(command);
        ExperimentalCardRecord second = service.issue(command);

        assertSame(stored[0], second);
        assertEquals(first.cardId(), second.cardId());
        assertEquals(ExperimentalCardStatus.ACTIVE, first.status());
        assertEquals(4, first.lastFour().length());
    }

    @Test
    void activeCardCanBeFrozenByItsOwner() {
        UUID userId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UUID cardId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(userId);
        authenticate("cards:lifecycle:own");
        when(privacy.mayAccess(any(), eq("PAYMENT_CARD"))).thenReturn(true);
        ExperimentalCardRecord active = card(cardId, accountId, userId, ExperimentalCardStatus.ACTIVE);
        ExperimentalCardRecord frozen = card(cardId, accountId, userId, ExperimentalCardStatus.FROZEN);
        when(cards.findById(cardId, true)).thenReturn(Optional.of(active));
        when(cards.updateStatus(cardId, ExperimentalCardStatus.ACTIVE, ExperimentalCardStatus.FROZEN, null)).thenReturn(1);
        when(cards.insertLifecycleEvent(any(), any(), any(), any(), any())).thenReturn(1);
        when(cards.findById(cardId, false)).thenReturn(Optional.of(frozen));

        ExperimentalCardRecord result = new ExperimentalCardService(cards, issuer, accounts, privacy, audit)
                .freeze(cardId, "USER_REQUEST");

        assertEquals(ExperimentalCardStatus.FROZEN, result.status());
    }

    @Test
    void physicalCardTypeIsRejectedByExperimentalScope() {
        authenticate("cards:issue:own");
        when(privacy.mayAccess(any(), eq("PAYMENT_CARD"))).thenReturn(true);
        assertThrows(ExperimentalCardException.class, () -> new ExperimentalCardService(cards, issuer, accounts, privacy, audit)
                .issue(new IssueExperimentalCardCommand(UUID.randomUUID(), "PHYSICAL", "USD", "card-key-1")));
    }

    private CustomerAccountRecord account(UUID accountId, UUID ownerId) {
        return new CustomerAccountRecord(accountId, "00000001", UUID.randomUUID(), ownerId, CustomerType.INDIVIDUAL,
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "USD", UUID.randomUUID(),
                CustomerAccountStatus.ACTIVE, UUID.randomUUID(), UUID.randomUUID(), ownerId, Instant.now(), Instant.now());
    }

    private ExperimentalCardRecord card(UUID cardId, UUID accountId, UUID ownerId, ExperimentalCardStatus status) {
        return new ExperimentalCardRecord(cardId, accountId, ownerId, "DIGITAL", "LOCAL_DIGITAL", "CARD-TEST-1234567890", "1234", "USD",
                status, "a".repeat(64), "b".repeat(64), ownerId, Instant.now(), Instant.now(),
                status == ExperimentalCardStatus.CANCELLED ? Instant.now() : null);
    }

    private void authenticate(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null,
                java.util.List.of(new SimpleGrantedAuthority(authority))));
    }
}
