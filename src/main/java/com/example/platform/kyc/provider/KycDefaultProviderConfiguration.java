package com.example.platform.kyc.provider;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class KycDefaultProviderConfiguration {

    @Bean
    @ConditionalOnMissingBean(MalwareScannerProvider.class)
    MalwareScannerProvider unavailableMalwareScannerProvider() {
        return ignored -> MalwareScanVerdict.UNAVAILABLE;
    }

    @Bean
    @ConditionalOnMissingBean(DocumentExtractionProvider.class)
    DocumentExtractionProvider unavailableDocumentExtractionProvider() {
        return (type, mime, bytes) -> new DocumentExtractionResult(
                "NO_OCR_PROVIDER", DocumentExtractionResult.Status.UNAVAILABLE, Map.of(), null);
    }

    @Bean
    @ConditionalOnMissingBean(IdentityVerificationProvider.class)
    IdentityVerificationProvider unconfiguredIdentityVerificationProvider() {
        return (type, mime, bytes) -> new IdentityVerificationResult(
                "NOT_CONFIGURED", IdentityVerificationResult.Status.NOT_CONFIGURED, "NO_OFFICIAL_PROVIDER", null);
    }
}
