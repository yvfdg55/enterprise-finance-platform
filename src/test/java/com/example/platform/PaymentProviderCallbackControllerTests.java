package com.example.platform;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.payment.application.PaymentProviderCallback;
import com.example.platform.payment.application.PaymentProviderCallbackService;
import com.example.platform.payment.application.PaymentRequestService;
import com.example.platform.payment.persistence.PaymentProviderInboxRepository;
import com.example.platform.privacy.application.PrivacyRedactor;
import com.example.platform.config.LocaleConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = com.example.platform.payment.api.PaymentRequestController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import(LocaleConfiguration.class)
class PaymentProviderCallbackControllerTests {
    @Autowired private MockMvc mockMvc;
    @MockBean private PaymentRequestService payments;
    @MockBean private PaymentProviderCallbackService callbacks;
    @MockBean private PrivacyRedactor privacyRedactor;

    @Test
    void receivesCallbackThroughProviderScopedEndpoint() throws Exception {
        UUID paymentId = UUID.randomUUID();
        UUID inboxId = UUID.randomUUID();
        var record = new PaymentProviderInboxRepository.InboxRecord(inboxId, "TEST", "event-1", paymentId,
                "a".repeat(64), "RECEIVED", Instant.parse("2026-01-01T00:00:00Z"), null, null);
        when(callbacks.receive(argThat(callback -> callback != null
                && callback.providerCode().equals("TEST")
                && callback.providerEventId().equals("event-1")
                && callback.paymentId().equals(paymentId)
                && callback.payloadDigest().equals("a".repeat(64))
                && callback.signature().equals("signature")))).thenReturn(record);

        mockMvc.perform(post("/api/payments/providers/TEST/callbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerEventId":"event-1","paymentId":"%s",
                                 "payloadDigest":"%s","signature":"signature"}
                                """.formatted(paymentId, "a".repeat(64))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inboxId").value(inboxId.toString()))
                .andExpect(jsonPath("$.providerCode").value("TEST"))
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        verify(callbacks).receive(argThat(callback -> callback.providerCode().equals("TEST")
                && callback.paymentId().equals(paymentId)));
    }

    @Test
    void rejectsMalformedCallbackBeforeCallingService() throws Exception {
        UUID paymentId = UUID.randomUUID();
        mockMvc.perform(post("/api/payments/providers/TEST/callbacks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerEventId":"","paymentId":"%s",
                                 "payloadDigest":"bad","signature":""}
                                """.formatted(paymentId)))
                .andExpect(status().isBadRequest());
    }
}
