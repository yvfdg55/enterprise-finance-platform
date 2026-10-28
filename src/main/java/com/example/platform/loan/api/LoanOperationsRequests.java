package com.example.platform.loan.api;

import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class LoanOperationsRequests {
    private LoanOperationsRequests() { }
    public record EarlySettlementRequest(@NotBlank String idempotencyKey) { }
    public record RescheduleRequest(int annualInterestRateBps, int installmentCount, @NotNull java.time.LocalDate firstDueDate,
            @NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String reasonCode) { }
    public record LedgerMappingRequest(@NotBlank @Pattern(regexp="[A-Z][A-Z0-9_-]{0,63}") String productCode,
            @NotBlank @Pattern(regexp="[A-Z]{3}") String currencyCode, @NotNull UUID loanAssetAccountId,
            UUID interestIncomeAccountId) { }
}
