package com.example.platform.loan.api;

import java.util.UUID;
import com.example.platform.loan.api.LoanLifecycleApiModels.AcceptOfferRequest;
import com.example.platform.loan.api.LoanLifecycleApiModels.ContractResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.CreateOfferRequest;
import com.example.platform.loan.api.LoanLifecycleApiModels.KeyRequest;
import com.example.platform.loan.api.LoanLifecycleApiModels.OfferResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.PayoffQuoteResponse;
import com.example.platform.loan.api.LoanLifecycleApiModels.RepayRequest;
import com.example.platform.loan.api.LoanLifecycleApiModels.RepaymentResponse;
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
@RequestMapping("/api/loans")
public class LoanLifecycleController {
    private final LoanLifecycleService loans;
    public LoanLifecycleController(LoanLifecycleService loans) { this.loans = loans; }

    @PostMapping("/applications/{applicationId}/offers")
    @ResponseStatus(HttpStatus.CREATED)
    public OfferResponse createOffer(@PathVariable UUID applicationId,
            @Valid @RequestBody CreateOfferRequest request) {
        return loans.createOffer(applicationId, request.productCode(), request.idempotencyKey());
    }

    @GetMapping("/offers/{offerId}")
    public OfferResponse getOffer(@PathVariable UUID offerId) { return loans.getOffer(offerId); }

    @PostMapping("/offers/{offerId}/accept")
    @ResponseStatus(HttpStatus.CREATED)
    public ContractResponse acceptOffer(@PathVariable UUID offerId,
            @Valid @RequestBody AcceptOfferRequest request) {
        return loans.acceptOffer(offerId, request.customerAccountId(), request.idempotencyKey());
    }

    @PostMapping("/contracts/{contractId}/disburse")
    public ContractResponse disburse(@PathVariable UUID contractId) { return loans.disburse(contractId); }

    @GetMapping("/contracts/{contractId}")
    public ContractResponse getContract(@PathVariable UUID contractId) { return loans.getContract(contractId); }

    @PostMapping("/contracts/{contractId}/repayments")
    @ResponseStatus(HttpStatus.CREATED)
    public RepaymentResponse repay(@PathVariable UUID contractId,
            @Valid @RequestBody RepayRequest request) {
        return loans.repay(contractId, request.amount(), request.idempotencyKey());
    }

    @GetMapping("/contracts/{contractId}/payoff-quote")
    public PayoffQuoteResponse payoffQuote(@PathVariable UUID contractId) { return loans.quotePayoff(contractId); }

    @PostMapping("/contracts/{contractId}/early-payoff")
    @ResponseStatus(HttpStatus.CREATED)
    public RepaymentResponse earlyPayoff(@PathVariable UUID contractId,
            @Valid @RequestBody KeyRequest request) {
        return loans.earlyPayoff(contractId, request.idempotencyKey());
    }

    @PostMapping("/contracts/{contractId}/repayments/{repaymentId}/reverse")
    public RepaymentResponse reverseRepayment(@PathVariable UUID contractId, @PathVariable UUID repaymentId,
            @Valid @RequestBody KeyRequest request) {
        return loans.reverseRepayment(contractId, repaymentId, request.idempotencyKey());
    }

    @PostMapping("/contracts/{contractId}/disbursement/reverse")
    public ContractResponse reverseDisbursement(@PathVariable UUID contractId,
            @Valid @RequestBody KeyRequest request) {
        return loans.reverseDisbursement(contractId, request.idempotencyKey());
    }
}
