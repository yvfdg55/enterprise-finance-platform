package com.example.platform.interest.api;

import java.util.List;
import java.util.UUID;

import com.example.platform.interest.application.InterestRateService;
import com.example.platform.interest.domain.InterestAccrualRecord;
import com.example.platform.interest.domain.InterestRateTierRecord;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
public class InterestRateController {
    private final InterestRateService interest;

    public InterestRateController(InterestRateService interest) {
        this.interest = interest;
    }

    @PostMapping("/account-products/{productId}/interest-rates")
    @PreAuthorize("hasAuthority('accounts:products:interest:update')")
    public ResponseEntity<InterestRateVersionRecord> create(@PathVariable UUID productId,
            @Valid @RequestBody CreateInterestRateVersionRequest request) {
        List<InterestRateTierRecord> tiers = request.tiers() == null ? List.of() : request.tiers().stream()
                .map(t -> new InterestRateTierRecord(UUID.randomUUID(), t.tierOrder(), t.lowerBalance(),
                        t.upperBalance(), t.annualRate())).toList();
        return ResponseEntity.status(HttpStatus.CREATED).body(interest.createVersion(productId, request.currencyCode(),
                request.rateType(), request.annualRate(), request.dayCountBasis(), request.accrualFrequency(),
                request.effectiveFrom(), request.effectiveTo(), tiers));
    }

    @PostMapping("/accounts/{accountId}/interest-accruals")
    @PreAuthorize("hasAuthority('accounts:interest:accrue')")
    public InterestAccrualRecord calculate(@PathVariable UUID accountId,
            @Valid @RequestBody CalculateInterestAccrualRequest request) {
        return interest.calculate(accountId, request.periodStart(), request.periodEnd());
    }
}
