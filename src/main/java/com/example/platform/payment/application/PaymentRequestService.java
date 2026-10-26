package com.example.platform.payment.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.domain.PaymentRequestRecord;
import com.example.platform.payment.domain.PaymentRequestStatus;
import com.example.platform.payment.persistence.PaymentRequestRepository;
import com.example.platform.payment.persistence.PaymentProviderOutboxRepository;
import com.example.platform.payment.provider.PaymentProvider;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentRequestService {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private final PaymentRequestRepository payments;
    private final PaymentProviderOutboxRepository outbox;
    private final PaymentProvider provider;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;

    public PaymentRequestService(PaymentRequestRepository payments, PaymentProviderOutboxRepository outbox,
            PaymentProvider provider,
            PrivacyAuthorizationPolicy privacy, AuditEventService audit) {
        this.payments = payments;
        this.outbox = outbox;
        this.provider = provider;
        this.privacy = privacy;
        this.audit = audit;
    }

    @Transactional
    public PaymentRequestRecord create(PaymentRequestCommand command) {
        IdentityPrincipal actor = requireActor("payments:requests:create");
        requirePrivacy();
        validate(command);
        String idempotencyHash = sha256(command.idempotencyKey());
        String requestHash = sha256(command.customerAccountId() + "|" + command.amount().stripTrailingZeros()
                + "|" + command.currencyCode() + "|" + command.channelCode() + "|" + command.requestFingerprint());
        var existing = payments.findByIdempotencyHash(idempotencyHash);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(requestHash)) {
                throw error(HttpStatus.CONFLICT, "PAYMENT_IDEMPOTENCY_CONFLICT", "error.payment.idempotency_conflict");
            }
            return existing.get();
        }
        Instant now = Instant.now();
        PaymentRequestRecord proposed = new PaymentRequestRecord(UUID.randomUUID(), command.customerAccountId(), null,
                command.amount(), command.currencyCode(), command.channelCode(), PaymentRequestStatus.INITIATED,
                provider.providerCode(), null, idempotencyHash, requestHash, actor.getUserId(), now, now, null, null, null);
        if (payments.insert(proposed) != 1) {
            return payments.findByIdempotencyHash(idempotencyHash).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "PAYMENT_IDEMPOTENCY_CONFLICT", "error.payment.idempotency_conflict"));
        }
        if (outbox.enqueue(proposed.paymentId(), proposed.providerCode(), "PAYMENT_REQUEST_CREATED",
                proposed.idempotencyKeyHash(), proposed.requestHash()) != 1) {
            throw error(HttpStatus.CONFLICT, "PAYMENT_OUTBOX_CONFLICT", "error.payment.outbox_conflict");
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "PAYMENT.REQUEST_CREATED", "PAYMENTS",
                proposed.paymentId(), "PAYMENT_REQUEST", command.customerAccountId(), null, null,
                proposed.status().name(), AuditOutcome.SUCCESS, "PAYMENT_REQUEST_CREATED", "PAYMENT_REQUEST_CREATED"));
        return proposed;
    }

    @Transactional(readOnly = true)
    public PaymentRequestRecord get(UUID paymentId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = requireActor(authentication, "payments:requests:read:own", "payments:requests:read:any");
        requirePrivacy();
        PaymentRequestRecord payment = payments.findById(paymentId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "PAYMENT_NOT_FOUND", "error.payment.not_found"));
        if (!has(authentication, "payments:requests:read:any") && !payment.createdByUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The payment request is not visible to this identity");
        }
        return payment;
    }

    private void validate(PaymentRequestCommand command) {
        if (command == null || command.customerAccountId() == null || command.amount() == null
                || command.amount().signum() <= 0 || command.currencyCode() == null
                || !command.currencyCode().matches("[A-Z]{3}") || command.channelCode() == null
                || !CODE.matcher(command.channelCode()).matches() || command.idempotencyKey() == null
                || !KEY.matcher(command.idempotencyKey()).matches() || command.requestFingerprint() == null
                || command.requestFingerprint().isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "PAYMENT_REQUEST_INVALID", "error.payment.request_invalid");
        }
    }

    private void requirePrivacy() {
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), "PAYMENT_REQUEST")) {
            throw new AccessDeniedException("Payment access requires customer-account privacy permission");
        }
    }

    private IdentityPrincipal requireActor(String authority) {
        return requireActor(SecurityContextHolder.getContext().getAuthentication(), authority);
    }

    private IdentityPrincipal requireActor(Authentication authentication, String... authorities) {
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal actor)
                || java.util.Arrays.stream(authorities).noneMatch(a -> has(authentication, a))) {
            throw new AccessDeniedException("The required payment authority is missing");
        }
        return actor;
    }

    private boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required", exception);
        }
    }

    private PaymentRequestException error(HttpStatus status, String code, String key) {
        return new PaymentRequestException(status, code, key);
    }
}
