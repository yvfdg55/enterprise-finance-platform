package com.example.platform.loan.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class LoanLifecycleRecords {
    private LoanLifecycleRecords() { }

    public record Product(String productCode, int version, String currencyCode,
            BigDecimal minimumPrincipal, BigDecimal maximumPrincipal,
            int minimumTermMonths, int maximumTermMonths,
            BigDecimal annualRate, BigDecimal originationFeeRate, boolean active) { }

    public record ScheduleLine(int installmentNo, LocalDate dueDate,
            BigDecimal principalDue, BigDecimal interestDue) { }

    public record Offer(UUID offerId, UUID applicationId, UUID ownerUserId, String productCode,
            int productVersion, UUID approvalWorkflowId, String currencyCode,
            BigDecimal principal, BigDecimal annualRate, BigDecimal feeAmount,
            BigDecimal netDisbursement, int termMonths, BigDecimal monthlyPayment,
            BigDecimal totalInterest, BigDecimal totalRepayment, Instant validUntil,
            String idempotencyKeyHash, String requestHash, UUID createdByUserId,
            Instant createdAt, List<ScheduleLine> schedule) {
        public Offer { schedule = List.copyOf(schedule); }
    }

    public record Contract(UUID contractId, UUID offerId, UUID applicationId, UUID ownerUserId,
            UUID customerAccountId, String currencyCode, BigDecimal principal,
            BigDecimal outstandingPrincipal, BigDecimal annualRate, BigDecimal feeAmount,
            BigDecimal monthlyPayment, int termMonths, String status,
            UUID disbursementLedgerEntryId, String acceptanceKeyHash, String acceptanceRequestHash,
            UUID acceptedByUserId, Instant acceptedAt, Instant disbursedAt) { }

    public record Installment(UUID installmentId, UUID contractId, int installmentNo,
            LocalDate dueDate, BigDecimal principalDue, BigDecimal interestDue,
            BigDecimal principalPaid, BigDecimal interestPaid, String status) { }

    public record Repayment(UUID repaymentId, UUID contractId, UUID customerAccountId,
            BigDecimal amount, BigDecimal principalAmount, BigDecimal interestAmount,
            boolean earlyPayoff, UUID ledgerEntryId, String idempotencyKeyHash,
            String requestHash, UUID createdByUserId, Instant createdAt) { }
}
