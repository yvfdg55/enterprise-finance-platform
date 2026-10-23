package com.example.platform.kyc.application;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.platform.kyc.domain.KycDocumentTypeRecord;
import com.example.platform.kyc.provider.DocumentExtractionResult;
import org.springframework.stereotype.Component;

@Component
public class KycRuleEngine {

    public record RuleResult(String code, Result result) {
        public enum Result {
            PASS,
            FAIL,
            UNVERIFIED
        }
    }

    public List<RuleResult> evaluate(
            KycDocumentTypeRecord type,
            DocumentExtractionResult extraction,
            List<Map<String, String>> previousFields) {
        List<RuleResult> results = new ArrayList<>();
        Map<String, String> fields = extraction.fields();

        for (String field : type.requiredFields()) {
            boolean present = fields.containsKey(field) && fields.get(field) != null && !fields.get(field).isBlank();
            results.add(new RuleResult("REQUIRED_FIELD_" + field.toUpperCase(),
                    extraction.status() != DocumentExtractionResult.Status.EXTRACTED
                            ? RuleResult.Result.UNVERIFIED
                            : present ? RuleResult.Result.PASS : RuleResult.Result.FAIL));
        }

        if (type.requiresExpiryDate()) {
            String expiry = fields.get("expiry_date");
            if (expiry == null || expiry.isBlank() || extraction.status() != DocumentExtractionResult.Status.EXTRACTED) {
                results.add(new RuleResult("DOCUMENT_EXPIRY", RuleResult.Result.UNVERIFIED));
            } else {
                try {
                    boolean current = LocalDate.parse(expiry).isAfter(LocalDate.now(ZoneOffset.UTC));
                    results.add(new RuleResult("DOCUMENT_EXPIRY",
                            current ? RuleResult.Result.PASS : RuleResult.Result.FAIL));
                } catch (DateTimeParseException exception) {
                    results.add(new RuleResult("DOCUMENT_EXPIRY", RuleResult.Result.FAIL));
                }
            }
        }

        for (String field : type.consistencyFields()) {
            String candidate = fields.get(field);
            if (candidate == null || candidate.isBlank() || extraction.status() != DocumentExtractionResult.Status.EXTRACTED) {
                results.add(new RuleResult("CROSS_DOCUMENT_" + field.toUpperCase(), RuleResult.Result.UNVERIFIED));
                continue;
            }
            Set<String> previousValues = previousFields.stream()
                    .map(previous -> previous.get(field))
                    .filter(value -> value != null && !value.isBlank())
                    .map(String::strip)
                    .map(value -> value.toLowerCase(java.util.Locale.ROOT))
                    .collect(java.util.stream.Collectors.toSet());
            boolean matches = previousValues.isEmpty() || previousValues.contains(candidate.strip().toLowerCase(java.util.Locale.ROOT));
            results.add(new RuleResult("CROSS_DOCUMENT_" + field.toUpperCase(),
                    matches ? RuleResult.Result.PASS : RuleResult.Result.FAIL));
        }
        return List.copyOf(results);
    }
}
