package com.example.platform.loan.api;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import com.example.platform.loan.domain.LoanPaymentResult;
public record LoanPaymentResponse(UUID paymentId, UUID installmentId, UUID ledgerEntryId, BigDecimal amount,
        BigDecimal principalAmount, BigDecimal interestAmount, String installmentStatus, Instant paidAt) {
    public static LoanPaymentResponse from(LoanPaymentResult r) { return new LoanPaymentResponse(r.paymentId(),r.installmentId(),r.ledgerEntryId(),r.amount(),r.principalAmount(),r.interestAmount(),r.installmentStatus(),r.paidAt()); }
}
