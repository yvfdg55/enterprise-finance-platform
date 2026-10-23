package com.example.platform.kyc.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.example.platform.customer.domain.CustomerType;
import com.example.platform.kyc.domain.KycDocumentTypeRecord;
import com.example.platform.kyc.provider.DocumentExtractionResult;
import org.junit.jupiter.api.Test;

class KycRuleEngineTests {

    private final KycRuleEngine engine = new KycRuleEngine();
    private final KycDocumentTypeRecord passport = new KycDocumentTypeRecord(
            "PASSPORT", CustomerType.INDIVIDUAL, "kyc.doc.passport", 10_000_000,
            true, Set.of("application/pdf"), Set.of("full_name", "expiry_date"), Set.of("full_name"));

    @Test
    void evaluatesExpiryRequiredFieldsAndCrossDocumentConsistencyWithoutReturningValues() {
        DocumentExtractionResult extracted = new DocumentExtractionResult("TEST_OCR",
                DocumentExtractionResult.Status.EXTRACTED,
                Map.of("full_name", "Synthetic Name", "expiry_date", "2000-01-01"), null);

        Map<String, KycRuleEngine.RuleResult.Result> outcomes = engine.evaluate(passport, extracted,
                        List.of(Map.of("full_name", "synthetic name")))
                .stream().collect(Collectors.toMap(KycRuleEngine.RuleResult::code, KycRuleEngine.RuleResult::result));

        assertEquals(KycRuleEngine.RuleResult.Result.PASS, outcomes.get("REQUIRED_FIELD_FULL_NAME"));
        assertEquals(KycRuleEngine.RuleResult.Result.PASS, outcomes.get("REQUIRED_FIELD_EXPIRY_DATE"));
        assertEquals(KycRuleEngine.RuleResult.Result.FAIL, outcomes.get("DOCUMENT_EXPIRY"));
        assertEquals(KycRuleEngine.RuleResult.Result.PASS, outcomes.get("CROSS_DOCUMENT_FULL_NAME"));

        Map<String, KycRuleEngine.RuleResult.Result> mismatch = engine.evaluate(passport, extracted,
                        List.of(Map.of("full_name", "Different Synthetic Name")))
                .stream().collect(Collectors.toMap(KycRuleEngine.RuleResult::code, KycRuleEngine.RuleResult::result));
        assertEquals(KycRuleEngine.RuleResult.Result.FAIL, mismatch.get("CROSS_DOCUMENT_FULL_NAME"));
    }

    @Test
    void unavailableExtractionRemainsUnverifiedRatherThanPassing() {
        DocumentExtractionResult unavailable = new DocumentExtractionResult("NO_PROVIDER",
                DocumentExtractionResult.Status.UNAVAILABLE, Map.of(), null);
        List<KycRuleEngine.RuleResult> results = engine.evaluate(passport, unavailable, List.of());

        assertEquals(4, results.size());
        assertEquals(Set.of(KycRuleEngine.RuleResult.Result.UNVERIFIED), results.stream()
                .map(KycRuleEngine.RuleResult::result).collect(Collectors.toSet()));
    }
}
