package com.example.platform.payment.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.payment.domain.PaymentProviderOutboxRecord;
import com.example.platform.payment.persistence.PaymentProviderOutboxRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class PaymentProviderOutboxServiceTests {
    @Mock PaymentProviderOutboxRepository outbox;
    @Mock IdentityPrincipal actor;

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void processorClaimsDueBatchWithoutInvokingProvider() {
        authenticate(true);
        var event = new PaymentProviderOutboxRecord(UUID.randomUUID(), UUID.randomUUID(), "DISABLED",
                "PAYMENT_REQUEST_CREATED", "a".repeat(64), "b".repeat(64), "CLAIMED", 1,
                java.time.Instant.now(), java.time.Instant.now(), null, null,
                java.time.Instant.now(), java.time.Instant.now());
        when(outbox.claimDue("DISABLED", 10)).thenReturn(List.of(event));

        assertEquals(List.of(event), new PaymentProviderOutboxService(outbox).claimDue("DISABLED", 10));
    }

    @Test
    void claimRequiresProcessorAuthority() {
        authenticate(false);
        assertThrows(AccessDeniedException.class,
                () -> new PaymentProviderOutboxService(outbox).claimDue("DISABLED", 10));
    }

    private void authenticate(boolean processor) {
        List<GrantedAuthority> authorities = processor
                ? List.of(new SimpleGrantedAuthority("payments:outbox:process")) : List.of();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, authorities));
    }
}
