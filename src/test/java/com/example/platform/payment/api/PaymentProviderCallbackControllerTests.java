package com.example.platform.payment.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import com.example.platform.payment.application.PaymentProviderCallback;
import com.example.platform.payment.application.PaymentProviderCallbackService;
import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.persistence.PaymentProviderInboxRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class PaymentProviderCallbackControllerTests {
    @Mock PaymentProviderCallbackService callbacks;

    @Test
    void hashesExactRawBodyAndReturnsAcceptedWithoutProviderPayload() throws Exception {
        UUID paymentId = UUID.randomUUID();
        byte[] body = ("{ \"paymentId\": \"" + paymentId + "\", \"status\": \"PAID\" }")
                .getBytes(StandardCharsets.UTF_8);
        when(callbacks.receive(any())).thenAnswer(invocation -> {
            PaymentProviderCallback callback = invocation.getArgument(0);
            return new PaymentProviderInboxRepository.InboxRecord(UUID.randomUUID(), "TEST_GATEWAY",
                    callback.providerEventId(), callback.paymentId(), callback.payloadDigest(), "RECEIVED",
                    Instant.now(), null, null);
        });

        var response = new PaymentProviderCallbackController(callbacks, new ObjectMapper())
                .receive("TEST_GATEWAY", "evt-1", "f".repeat(64), body);

        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals(new PaymentProviderCallbackController.PaymentCallbackReceivedResponse("evt-1", "RECEIVED"),
                response.getBody());
        ArgumentCaptor<PaymentProviderCallback> captor = ArgumentCaptor.forClass(PaymentProviderCallback.class);
        verify(callbacks).receive(captor.capture());
        assertEquals(paymentId, captor.getValue().paymentId());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)),
                captor.getValue().payloadDigest());
        assertEquals("f".repeat(64), captor.getValue().signature());
    }

    @Test
    void rejectsMalformedOrOversizedPayloadBeforeCallingCallbackService() {
        var controller = new PaymentProviderCallbackController(callbacks, new ObjectMapper());
        PaymentRequestException malformed = assertThrows(PaymentRequestException.class,
                () -> controller.receive("TEST_GATEWAY", "evt-1", "f".repeat(64), "{}".getBytes(StandardCharsets.UTF_8)));
        assertEquals(HttpStatus.BAD_REQUEST, malformed.status());
        PaymentRequestException oversized = assertThrows(PaymentRequestException.class,
                () -> controller.receive("TEST_GATEWAY", "evt-1", "f".repeat(64), new byte[65_537]));
        assertEquals(HttpStatus.BAD_REQUEST, oversized.status());
        verify(callbacks, never()).receive(any());
    }
}
