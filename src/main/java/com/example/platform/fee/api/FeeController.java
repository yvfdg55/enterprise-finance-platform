package com.example.platform.fee.api;

import java.util.UUID;

import com.example.platform.fee.application.FeeService;
import com.example.platform.fee.domain.FeeQuoteRecord;
import com.example.platform.fee.domain.FeeVersionRecord;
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
public class FeeController {
    private final FeeService fees;
    public FeeController(FeeService fees) { this.fees = fees; }

    @PostMapping("/account-products/{productId}/fees")
    @PreAuthorize("hasAuthority('accounts:products:fees:update')")
    public ResponseEntity<FeeVersionRecord> create(@PathVariable UUID productId, @Valid @RequestBody CreateFeeVersionRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(fees.createVersion(productId,r.currencyCode(),r.channelCode(),r.feeType(),r.fixedAmount(),r.percentageRate(),r.minimumAmount(),r.maximumAmount(),r.effectiveFrom(),r.effectiveTo()));
    }

    @PostMapping("/transaction-operations/{operationId}/fee-quote")
    @PreAuthorize("hasAuthority('transaction:operations:fee:quote')")
    public FeeQuoteRecord quote(@PathVariable UUID operationId, @Valid @RequestBody CreateFeeQuoteRequest r) {
        return fees.quote(operationId,r.accountId(),r.currencyCode(),r.channelCode(),r.baseAmount());
    }

    @PostMapping("/fee-exemptions")
    @PreAuthorize("hasAuthority('accounts:fees:exemption')")
    public ResponseEntity<Void> exemption(@Valid @RequestBody CreateFeeExemptionRequest r) {
        fees.createExemption(r.accountId(),r.productId(),r.currencyCode(),r.channelCode(),r.effectiveFrom(),r.effectiveTo(),r.reasonCode());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }
}
