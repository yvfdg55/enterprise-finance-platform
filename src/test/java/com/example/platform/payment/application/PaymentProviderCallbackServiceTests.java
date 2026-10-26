package com.example.platform.payment.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.persistence.PaymentProviderInboxRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentProviderCallbackServiceTests {
    @Mock PaymentProviderInboxRepository inbox;
    @Mock PaymentProviderSignatureVerifier verifier;

    @Test
    void invalidSignatureIsRejectedBeforeInboxInsert() {
        var callback = callback("a".repeat(64));
        when(verifier.verify(any(), any(), any(), any())).thenReturn(false);

        assertThrows(PaymentRequestException.class,
                () -> new PaymentProviderCallbackService(inbox, verifier).receive(callback));
    }

    @Test
    void sameVerifiedEventAndDigestIsIdempotent() {
        var callback = callback("a".repeat(64));
        var existing = new PaymentProviderInboxRepository.InboxRecord(UUID.randomUUID(), "TEST", "event-1",
                callback.paymentId(), callback.payloadDigest(), "RECEIVED", java.time.Instant.now(), null, null);
        when(verifier.verify(any(), any(), any(), any())).thenReturn(true);
        when(inbox.find("TEST", "event-1")).thenReturn(Optional.of(existing));

        assertEquals(existing, new PaymentProviderCallbackService(inbox, verifier).receive(callback));
    }

    @Test
    void sameEventWithDifferentDigestIsRejected() {
        var callback = callback("a".repeat(64));
        var existing = new PaymentProviderInboxRepository.InboxRecord(UUID.randomUUID(), "TEST", "event-1",
                callback.paymentId(), "b".repeat(64), "RECEIVED", java.time.Instant.now(), null, null);
        when(verifier.verify(any(), any(), any(), any())).thenReturn(true);
        when(inbox.find("TEST", "event-1")).thenReturn(Optional.of(existing));

        assertThrows(PaymentRequestException.class,
                () -> new PaymentProviderCallbackService(inbox, verifier).receive(callback));
    }

    private PaymentProviderCallback callback(String digest) {
        return new PaymentProviderCallback("TEST", "event-1", UUID.randomUUID(), digest, "signature");
    }
}
