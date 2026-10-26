package com.example.platform.loan.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public final class LoanLifecycleApiModels {
    private LoanLifecycleApiModels() { }

    public record CreateOfferRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_-]{0,47}") String productCode,
            @NotBlank @Size(min = 8, max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }

    public record AcceptOfferRequest(
            @NotNull UUID customerAccountId,
            @NotBlank @Size(min = 8, max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }

    public record RepayRequest(
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @NotBlank @Size(min = 8, max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }

    public record KeyRequest(
            @NotBlank @Size(min = 8, max = 128) @Pattern(regexp = "[A-Za-z0-9._:-]{8,128}") String idempotencyKey) { }

    public record ScheduleLine(int installmentNo, LocalDate dueDate,
            BigDecimal principalDue, BigDecimal interestDue,
            BigDecimal principalPaid, BigDecimal interestPaid, String status) { }

    public record OfferResponse(UUID offerId, UUID applicationId, UUID ownerUserId,
            UUID approvalWorkflowId, String approvalStatus, String productCode, int productVersion,
            String currencyCode, BigDecimal principal, BigDecimal annualRate,
            BigDecimal originationFeeAmount, BigDecimal netDisbursementAmount,
            int termMonths, BigDecimal monthlyPayment, BigDecimal totalInterest,
            BigDecimal totalRepayment, Instant validUntil, boolean demoOnly,
            List<ScheduleLine> schedule) {
        public OfferResponse { schedule = List.copyOf(schedule); }
    }

    public record ContractResponse(UUID contractId, UUID offerId, UUID applicationId,
            UUID customerAccountId, String currencyCode, BigDecimal principal,
            BigDecimal outstandingPrincipal, BigDecimal annualRate, BigDecimal monthlyPayment,
            int termMonths, String status, UUID disbursementLedgerEntryId,
            Instant acceptedAt, Instant disbursedAt, boolean demoOnly,
            List<ScheduleLine> schedule) {
        public ContractResponse { schedule = List.copyOf(schedule); }
    }

    public record RepaymentResponse(UUID repaymentId, UUID contractId, BigDecimal amount,
            BigDecimal principalAmount, BigDecimal interestAmount, boolean earlyPayoff,
            UUID ledgerEntryId, Instant createdAt, boolean demoOnly) { }

    public record PayoffQuoteResponse(UUID contractId, String currencyCode,
            BigDecimal outstandingPrincipal, BigDecimal interestDue,
            BigDecimal payoffAmount, LocalDate calculatedAsOf, boolean demoOnly) { }
}
