package com.example.platform.payment.application;

import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.persistence.PaymentProviderInboxRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentProviderCallbackService {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern EVENT_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private final PaymentProviderInboxRepository inbox;
    private final PaymentProviderSignatureVerifier verifier;

    public PaymentProviderCallbackService(PaymentProviderInboxRepository inbox,
            PaymentProviderSignatureVerifier verifier) {
        this.inbox = inbox;
        this.verifier = verifier;
    }

    /** Records a verified callback exactly once; financial state changes are a separate processing step. */
    @Transactional
    public PaymentProviderInboxRepository.InboxRecord receive(PaymentProviderCallback callback) {
        validate(callback);
        if (!verifier.verify(callback.providerCode(), callback.providerEventId(), callback.payloadDigest(),
                callback.signature())) {
            throw error(HttpStatus.UNAUTHORIZED, "PAYMENT_CALLBACK_SIGNATURE_INVALID",
                    "error.payment.callback_signature_invalid");
        }
        var existing = inbox.find(callback.providerCode(), callback.providerEventId());
        if (existing.isPresent()) {
            if (!existing.get().payloadDigest().equals(callback.payloadDigest())) {
                throw error(HttpStatus.CONFLICT, "PAYMENT_CALLBACK_REPLAY_CONFLICT",
                        "error.payment.callback_replay_conflict");
            }
            return existing.get();
        }
        var record = new PaymentProviderInboxRepository.InboxRecord(UUID.randomUUID(), callback.providerCode(),
                callback.providerEventId(), callback.paymentId(), callback.payloadDigest(), "RECEIVED",
                java.time.Instant.now(), null, null);
        if (inbox.insert(record) != 1) {
            return inbox.find(callback.providerCode(), callback.providerEventId()).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "PAYMENT_CALLBACK_REPLAY_CONFLICT",
                            "error.payment.callback_replay_conflict"));
        }
        return record;
    }

    private void validate(PaymentProviderCallback callback) {
        if (callback == null || callback.providerCode() == null || !CODE.matcher(callback.providerCode()).matches()
                || callback.providerEventId() == null || !EVENT_ID.matcher(callback.providerEventId()).matches()
                || callback.paymentId() == null || callback.payloadDigest() == null
                || !DIGEST.matcher(callback.payloadDigest()).matches() || callback.signature() == null
                || callback.signature().isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "PAYMENT_CALLBACK_INVALID", "error.payment.callback_invalid");
        }
    }

    private PaymentRequestException error(HttpStatus status, String code, String key) {
        return new PaymentRequestException(status, code, key);
    }
}
