package com.example.platform.kyc.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SyntheticMarkerDocumentExtractionProviderTests {

    private final SyntheticMarkerDocumentExtractionProvider provider =
            new SyntheticMarkerDocumentExtractionProvider();

    @Test
    void extractsOnlyExplicitSyntheticMarkerValuesAndProvidesNoConfidenceClaim() {
        byte[] sample = ("%PDF-1.7\nEFP-SYNTHETIC-KYC-DEMO-V1\n"
                + "full_name=Synthetic Sample Applicant\nexpiry_date=2099-12-31\n"
                + "national_id=12345678901234\n%%EOF")
                .getBytes(StandardCharsets.ISO_8859_1);

        DocumentExtractionResult result = provider.extract("PASSPORT", "application/pdf", sample);

        assertEquals("SYNTHETIC_DEMO", result.providerCode());
        assertEquals(DocumentExtractionResult.Status.EXTRACTED, result.status());
        assertEquals("Synthetic Sample Applicant", result.fields().get("full_name"));
        assertEquals("2099-12-31", result.fields().get("expiry_date"));
        assertEquals(2, result.fields().size());
        assertEquals(null, result.confidence());
    }

    @Test
    void neverClaimsOcrForAnUnmarkedRealisticFile() {
        DocumentExtractionResult result = provider.extract("PASSPORT", "application/pdf",
                "%PDF-1.7\nordinary file bytes\n%%EOF".getBytes(StandardCharsets.ISO_8859_1));
        assertEquals(DocumentExtractionResult.Status.UNAVAILABLE, result.status());
        assertTrue(result.fields().isEmpty());
    }
}
