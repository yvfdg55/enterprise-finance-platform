package com.example.platform.loan.api;

import com.example.platform.loan.application.LoanDemoProductVersionResponse;
import com.example.platform.loan.application.LoanDemoProductVersionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/loans/demo-products")
public class LoanDemoProductVersionController {
    private final LoanDemoProductVersionService products;

    public LoanDemoProductVersionController(LoanDemoProductVersionService products) {
        this.products = products;
    }

    @PostMapping("/versions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('loans:products:manage') and @privacyAuthorizationPolicy.mayAccess(authentication, 'LOAN_APPLICATION')")
    public LoanDemoProductVersionResponse createVersion(
            @Valid @RequestBody CreateLoanDemoProductVersionRequest request) {
        return products.create(request);
    }
}
