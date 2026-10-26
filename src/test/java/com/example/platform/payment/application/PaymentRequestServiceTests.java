package com.example.platform.payment.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.domain.PaymentRequestRecord;
import com.example.platform.payment.persistence.PaymentRequestRepository;
import com.example.platform.payment.persistence.PaymentProviderOutboxRepository;
import com.example.platform.payment.provider.PaymentProvider;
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
class PaymentRequestServiceTests {
    @Mock PaymentRequestRepository payments;
    @Mock PaymentProviderOutboxRepository outbox;
    @Mock PaymentProvider provider;
    @Mock PrivacyAuthorizationPolicy privacy;
    @Mock AuditEventService audit;
    @Mock IdentityPrincipal actor;

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void identicalIdempotencyRequestReturnsExistingRecord() {
        UUID userId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(userId);
        authenticate("payments:requests:create");
        when(privacy.mayAccess(any(), eq("PAYMENT_REQUEST"))).thenReturn(true);
        when(provider.providerCode()).thenReturn("DISABLED");
        PaymentRequestCommand command = command("fingerprint-a");
        PaymentRequestRecord created = new PaymentRequestRecord(UUID.randomUUID(), command.customerAccountId(), null,
                command.amount(), command.currencyCode(), command.channelCode(),
                com.example.platform.payment.domain.PaymentRequestStatus.INITIATED, "DISABLED", null,
                "hash", "request", userId, java.time.Instant.now(), java.time.Instant.now(), null, null, null);
        PaymentRequestRecord[] stored = new PaymentRequestRecord[1];
        when(payments.findByIdempotencyHash(any())).thenAnswer(invocation ->
                stored[0] == null ? Optional.empty() : Optional.of(stored[0]));
        when(payments.insert(any())).thenAnswer(invocation -> {
            stored[0] = invocation.getArgument(0);
            return 1;
        });

        when(outbox.enqueue(any(), eq("DISABLED"), eq("PAYMENT_REQUEST_CREATED"), any(), any())).thenReturn(1);
        PaymentRequestService service = new PaymentRequestService(payments, outbox, provider, privacy, audit);
        PaymentRequestRecord first = service.create(command);
        PaymentRequestRecord second = service.create(command);

        assertSame(stored[0], second);
        assertEquals("DISABLED", first.providerCode());
    }

    @Test
    void changedPayloadWithSameIdempotencyKeyIsRejected() {
        UUID userId = UUID.randomUUID();
        authenticate("payments:requests:create");
        when(privacy.mayAccess(any(), eq("PAYMENT_REQUEST"))).thenReturn(true);
        PaymentRequestCommand first = command("fingerprint-a");
        PaymentRequestRecord existing = new PaymentRequestRecord(UUID.randomUUID(), first.customerAccountId(), null,
                first.amount(), first.currencyCode(), first.channelCode(),
                com.example.platform.payment.domain.PaymentRequestStatus.INITIATED, "DISABLED", null,
                "different", "different", userId, java.time.Instant.now(), java.time.Instant.now(), null, null, null);
        when(payments.findByIdempotencyHash(any())).thenReturn(Optional.of(existing));

        assertThrows(PaymentRequestException.class,
                () -> new PaymentRequestService(payments, outbox, provider, privacy, audit).create(first));
    }

    private PaymentRequestCommand command(String fingerprint) {
        return new PaymentRequestCommand(UUID.randomUUID(), new BigDecimal("10.00"), "USD", "CARD",
                "payment-key-1", fingerprint);
    }

    private void authenticate(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null,
                java.util.List.of(new SimpleGrantedAuthority(authority))));
    }
}
