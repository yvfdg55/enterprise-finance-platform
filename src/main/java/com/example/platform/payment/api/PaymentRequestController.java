package com.example.platform.payment.api;

import java.util.UUID;

import com.example.platform.payment.application.PaymentRequestCommand;
import com.example.platform.payment.application.PaymentRequestService;
import com.example.platform.payment.application.PaymentProviderCallback;
import com.example.platform.payment.application.PaymentProviderCallbackService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentRequestController {
    private final PaymentRequestService payments;
    private final PaymentProviderCallbackService callbacks;

    public PaymentRequestController(PaymentRequestService payments, PaymentProviderCallbackService callbacks) {
        this.payments = payments;
        this.callbacks = callbacks;
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentRequestResponse create(@Valid @RequestBody CreatePaymentRequest request) {
        return PaymentRequestResponse.from(payments.create(new PaymentRequestCommand(request.customerAccountId(),
                request.amount(), request.currencyCode(), request.channelCode(), request.idempotencyKey(),
                request.requestFingerprint())));
    }

    @GetMapping("/requests/{paymentId}")
    public PaymentRequestResponse get(@PathVariable UUID paymentId) {
        return PaymentRequestResponse.from(payments.get(paymentId));
    }

    @PostMapping("/providers/{providerCode}/callbacks")
    public PaymentProviderCallbackResponse callback(@PathVariable String providerCode,
            @Valid @RequestBody PaymentProviderCallbackRequest request) {
        var record = callbacks.receive(new PaymentProviderCallback(providerCode, request.providerEventId(),
                request.paymentId(), request.payloadDigest(), request.signature()));
        return PaymentProviderCallbackResponse.from(record);
    }
}
