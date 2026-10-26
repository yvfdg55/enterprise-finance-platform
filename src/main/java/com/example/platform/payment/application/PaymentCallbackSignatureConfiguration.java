package com.example.platform.payment.application;

import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentCallbackSignatureConfiguration {
    @Bean
    PaymentProviderSignatureVerifier paymentProviderSignatureVerifier(Environment environment) {
        String providerSecrets = environment.getProperty("payment.callbacks.hmac-secrets", "");
        return providerSecrets.isBlank()
                ? new DisabledPaymentProviderSignatureVerifier()
                : new ConfiguredPaymentProviderSignatureVerifier(providerSecrets);
    }
}
