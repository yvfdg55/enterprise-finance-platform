package com.example.platform.loan.api;

import java.util.UUID;

import com.example.platform.loan.application.LoanApplicationCommand;
import com.example.platform.loan.application.LoanApplicationService;
import com.example.platform.loan.application.LoanCreditAssessmentCommand;
import com.example.platform.loan.application.LoanCreditAssessmentService;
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

    public LoanApplicationController(LoanApplicationService applications, LoanCreditAssessmentService creditAssessments) {
        this.applications = applications;
        this.creditAssessments = creditAssessments;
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
}
