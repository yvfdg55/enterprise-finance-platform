package com.example.platform.payment.application;

import java.util.List;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.payment.domain.PaymentProviderOutboxRecord;
import com.example.platform.payment.persistence.PaymentProviderOutboxRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentProviderOutboxService {
    private final PaymentProviderOutboxRepository outbox;

    public PaymentProviderOutboxService(PaymentProviderOutboxRepository outbox) { this.outbox = outbox; }

    /** Claims due events locally. It deliberately does not call a provider or mark events SENT. */
    @Transactional
    public List<PaymentProviderOutboxRecord> claimDue(String providerCode, int limit) {
        requireProcessor();
        if (providerCode == null || providerCode.isBlank() || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Invalid outbox claim parameters");
        }
        return outbox.claimDue(providerCode, limit);
    }

    private void requireProcessor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal)
                || authentication.getAuthorities().stream()
                        .noneMatch(authority -> authority.getAuthority().equals("payments:outbox:process"))) {
            throw new AccessDeniedException("The payment outbox processor authority is missing");
        }
    }
}
