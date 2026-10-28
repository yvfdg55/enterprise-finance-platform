package com.example.platform.loan.api;

import java.util.UUID;

import com.example.platform.loan.application.LoanApplicationCommand;
import com.example.platform.loan.application.LoanApplicationService;
import com.example.platform.loan.application.LoanCreditAssessmentCommand;
import com.example.platform.loan.application.LoanCreditAssessmentService;
import com.example.platform.loan.application.ApproveLoanApplicationCommand;
import com.example.platform.loan.application.LoanRepaymentService;
import com.example.platform.loan.application.LoanLifecycleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/loans/applications")
public class LoanApplicationController {
    private final LoanApplicationService applications;
    private final LoanCreditAssessmentService creditAssessments;
    private final LoanRepaymentService repayments;
    private final LoanLifecycleService lifecycle;

    public LoanApplicationController(LoanApplicationService applications, LoanCreditAssessmentService creditAssessments,
            LoanRepaymentService repayments, LoanLifecycleService lifecycle) {
        this.applications = applications;
        this.creditAssessments = creditAssessments;
        this.repayments = repayments;
        this.lifecycle = lifecycle;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LoanApplicationResponse create(@Valid @RequestBody CreateLoanApplicationRequest request) {
        return LoanApplicationResponse.from(applications.create(new LoanApplicationCommand(request.customerProfileId(),
                request.disbursementAccountId(), request.productCode(), request.currencyCode(), request.requestedAmount(),
                request.termMonths(), request.purposeCode(), request.idempotencyKey())));
    }

    @GetMapping("/{applicationId}")
    public LoanApplicationResponse get(@PathVariable UUID applicationId) {
        return LoanApplicationResponse.from(applications.get(applicationId));
    }

    @PostMapping("/{applicationId}/credit-assessment")
    public LoanCreditAssessmentResponse assess(@PathVariable UUID applicationId,
            @Valid @RequestBody LoanCreditAssessmentRequest request) {
        return LoanCreditAssessmentResponse.from(creditAssessments.assess(applicationId,
                new LoanCreditAssessmentCommand(request.monthlyIncome(), request.monthlyObligations())));
    }

    @GetMapping("/{applicationId}/credit-assessment")
    public LoanCreditAssessmentResponse getAssessment(@PathVariable UUID applicationId) {
        return LoanCreditAssessmentResponse.from(creditAssessments.get(applicationId));
    }

    @PostMapping("/{applicationId}/approve")
    public LoanRepaymentScheduleResponse approve(@PathVariable UUID applicationId,
            @Valid @RequestBody ApproveLoanApplicationRequest request) {
        return LoanRepaymentScheduleResponse.from(repayments.approveAndSchedule(applicationId,
                new ApproveLoanApplicationCommand(request.annualInterestRateBps(), request.installmentCount(),
                        request.firstDueDate())));
    }

    @GetMapping("/{applicationId}/repayment-schedule")
    public LoanRepaymentScheduleResponse getSchedule(@PathVariable UUID applicationId) {
        return LoanRepaymentScheduleResponse.from(repayments.getSchedule(applicationId));
    }

    @PostMapping("/{applicationId}/disburse")
    public java.util.Map<String, UUID> disburse(@PathVariable UUID applicationId) {
        return java.util.Map.of("ledgerEntryId", lifecycle.disburse(applicationId));
    }

    @PostMapping("/installments/{installmentId}/collect")
    public LoanPaymentResponse collect(@PathVariable UUID installmentId,
            @Valid @RequestBody CollectLoanInstallmentRequest request) {
        return LoanPaymentResponse.from(lifecycle.collect(installmentId, request.amount(), request.idempotencyKey()));
    }

    @PostMapping("/delinquency/mark-overdue")
    public java.util.Map<String, Integer> markOverdue() {
        return java.util.Map.of("markedOverdue", lifecycle.markOverdue(java.time.LocalDate.now()));
    }

    @PostMapping("/{applicationId}/early-settlement")
    public LoanPaymentResponse settleEarly(@PathVariable UUID applicationId,
            @Valid @RequestBody LoanOperationsRequests.EarlySettlementRequest request) {
        return LoanPaymentResponse.from(lifecycle.settleEarly(applicationId, request.idempotencyKey()));
    }

    @PostMapping("/{applicationId}/reschedule")
    public LoanRepaymentScheduleResponse reschedule(@PathVariable UUID applicationId,
            @Valid @RequestBody LoanOperationsRequests.RescheduleRequest request) {
        return LoanRepaymentScheduleResponse.from(lifecycle.reschedule(applicationId, request.annualInterestRateBps(),
                request.installmentCount(), request.firstDueDate(), request.reasonCode()));
    }

    @PostMapping("/ledger-mappings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void configureLedgerMapping(@Valid @RequestBody LoanOperationsRequests.LedgerMappingRequest request) {
        lifecycle.configureLedgerMapping(request.productCode(), request.currencyCode(), request.loanAssetAccountId(),
                request.interestIncomeAccountId());
    }
}
