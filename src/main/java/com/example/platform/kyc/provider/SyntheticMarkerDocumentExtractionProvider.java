package com.example.platform.kyc.provider;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Opt-in demo provider. It parses only explicit synthetic markers and never performs OCR or identity verification.
 * Activate with the {@code kyc-demo} profile only for synthetic demonstration data.
 */
@Component
@Profile("kyc-demo")
public class SyntheticMarkerDocumentExtractionProvider implements DocumentExtractionProvider {

    private static final String MARKER = "EFP-SYNTHETIC-KYC-DEMO-V1";
    private static final Pattern SYNTHETIC_VALUE = Pattern.compile("Synthetic [A-Za-z0-9 .,'-]{1,96}");
    private static final Pattern DATE_VALUE = Pattern.compile("20[3-9][0-9]-[0-1][0-9]-[0-3][0-9]");

    @Override
    public DocumentExtractionResult extract(String documentTypeCode, String detectedMimeType, byte[] documentBytes) {
        String content = new String(documentBytes, StandardCharsets.ISO_8859_1);
        if (!content.contains(MARKER)) {
            return unavailable();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : content.split("\\R")) {
            int separator = line.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            String key = line.substring(0, separator).strip();
            String value = line.substring(separator + 1).strip();
            if (SetOfSupportedFields.contains(key) && SYNTHETIC_VALUE.matcher(value).matches()) {
                fields.put(key, value);
            } else if ("expiry_date".equals(key) && DATE_VALUE.matcher(value).matches()) {
                fields.put(key, value);
            }
        }
        if (fields.isEmpty()) {
            return new DocumentExtractionResult("SYNTHETIC_DEMO", DocumentExtractionResult.Status.FAILED,
                    Map.of(), null);
        }
        return new DocumentExtractionResult("SYNTHETIC_DEMO", DocumentExtractionResult.Status.EXTRACTED,
                fields, null);
    }

    private DocumentExtractionResult unavailable() {
        return new DocumentExtractionResult("SYNTHETIC_DEMO", DocumentExtractionResult.Status.UNAVAILABLE,
                Map.of(), null);
    }

    private static final class SetOfSupportedFields {
        private static boolean contains(String field) {
            return field.equals("full_name") || field.equals("legal_name") || field.equals("address");
        }
    }
}
