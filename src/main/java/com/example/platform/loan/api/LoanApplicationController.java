package com.example.platform.loan.api;

import java.util.UUID;
import com.example.platform.loan.application.LoanApplicationService;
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

    public LoanApplicationController(LoanApplicationService applications) {
        this.applications = applications;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LoanApplicationResponse apply(@Valid @RequestBody CreateLoanApplicationRequest request) {
        var application = applications.apply(request.requestedAmount(), request.currencyCode(),
                request.requestedTermMonths(), request.idempotencyKey());
        return LoanApplicationResponse.from(application, applications.get(application.loanApplicationId()).workflow());
    }

    @GetMapping("/{applicationId}")
    public LoanApplicationResponse get(@PathVariable UUID applicationId) {
        var view = applications.get(applicationId);
        return LoanApplicationResponse.from(view.application(), view.workflow());
    }
}
