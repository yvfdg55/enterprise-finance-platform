package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import com.example.platform.transfer.api.InternalTransferApiModels;
import com.example.platform.transfer.domain.InternalTransferStatus;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class InternalTransferValidationTests {
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void acceptsWellFormedTransferRequest() {
        var request = new InternalTransferApiModels.CreateRequest(UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("10.00"), "USD", "transfer-123");
        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void rejectsInvalidCurrencyAndIdempotencyKey() {
        var request = new InternalTransferApiModels.CreateRequest(UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("10.00"), "US", "short");
        Set<String> fields = validator.validate(request).stream().map(v -> v.getPropertyPath().toString()).collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("currencyCode", "idempotencyKey"), fields);
    }

    @Test
    void exposesExplicitTransferLifecycleStates() {
        assertEquals(4, InternalTransferStatus.values().length);
        assertEquals(InternalTransferStatus.COMPLETED, InternalTransferStatus.valueOf("COMPLETED"));
        assertEquals(InternalTransferStatus.FAILED, InternalTransferStatus.valueOf("FAILED"));
    }
}
