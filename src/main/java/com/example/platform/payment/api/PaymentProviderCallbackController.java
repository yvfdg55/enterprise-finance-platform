package com.example.platform.payment.api;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

import com.example.platform.payment.application.PaymentProviderCallback;
import com.example.platform.payment.application.PaymentProviderCallbackService;
import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.payment.persistence.PaymentProviderInboxRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Generic signed callback ingress; disabled unless explicitly enabled in deployment configuration. */
@RestController
@RequestMapping("/api/payments/providers")
@ConditionalOnProperty(name = "payment.callbacks.http-enabled", havingValue = "true")
public class PaymentProviderCallbackController {
    private static final int MAX_BODY_BYTES = 65_536;
    private final PaymentProviderCallbackService callbacks;
    private final ObjectMapper objectMapper;

    public PaymentProviderCallbackController(PaymentProviderCallbackService callbacks, ObjectMapper objectMapper) {
        this.callbacks = callbacks;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/{providerCode}/callbacks")
    public ResponseEntity<PaymentCallbackReceivedResponse> receive(
            @PathVariable String providerCode,
            @RequestHeader(name = "X-Payment-Event-Id", required = false) String eventId,
            @RequestHeader(name = "X-Payment-Signature", required = false) String signature,
            @RequestBody(required = false) byte[] rawBody) {
        if (rawBody == null || rawBody.length == 0 || rawBody.length > MAX_BODY_BYTES) {
            throw invalidCallback();
        }
        UUID paymentId = parsePaymentId(rawBody);
        String payloadDigest = sha256(rawBody);
        PaymentProviderInboxRepository.InboxRecord received = callbacks.receive(
                new PaymentProviderCallback(providerCode, eventId, paymentId, payloadDigest, signature));
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new PaymentCallbackReceivedResponse(received.providerEventId(), received.status()));
    }

    private UUID parsePaymentId(byte[] rawBody) {
        try {
            JsonNode payload = objectMapper.readTree(rawBody);
            if (payload == null || !payload.isObject() || !payload.path("paymentId").isTextual()) {
                throw invalidCallback();
            }
            return UUID.fromString(payload.path("paymentId").textValue());
        } catch (IOException | IllegalArgumentException exception) {
            throw invalidCallback();
        }
    }

    private String sha256(byte[] rawBody) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rawBody));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    private PaymentRequestException invalidCallback() {
        return new PaymentRequestException(HttpStatus.BAD_REQUEST,
                "PAYMENT_CALLBACK_INVALID", "error.payment.callback_invalid");
    }

    public record PaymentCallbackReceivedResponse(String eventId, String status) {}
}
