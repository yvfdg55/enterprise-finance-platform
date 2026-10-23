package com.example.platform.accounts.api;

import java.util.UUID;

import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
public class CustomerAccountController {

    private final CustomerAccountService accounts;
    private final CustomerAccountLedgerMappingService mappings;

    public CustomerAccountController(CustomerAccountService accounts,
            CustomerAccountLedgerMappingService mappings) {
        this.accounts = accounts;
        this.mappings = mappings;
    }

    @PostMapping
    public ResponseEntity<CustomerAccountOpeningResponse> open(
            @Valid @RequestBody OpenCustomerAccountRequest request) {
        var account = accounts.open(request.customerProfileId(), request.baseCurrency(),
                request.approvedWorkflowRequestId(), request.reasonCode());
        return ResponseEntity.status(HttpStatus.CREATED).body(new CustomerAccountOpeningResponse(
                CustomerAccountResponse.from(account), request.approvedWorkflowRequestId()));
    }

    @GetMapping("/{accountId}")
    public CustomerAccountResponse get(@PathVariable UUID accountId) {
        return CustomerAccountResponse.from(accounts.get(accountId));
    }

    @GetMapping("/{accountId}/balance")
    public CustomerAccountBalanceResponse balance(@PathVariable UUID accountId) {
        var result = accounts.readBalance(accountId);
        return new CustomerAccountBalanceResponse(result.account().accountId(), result.account().accountNumber(),
                result.account().baseCurrency(), result.amount(), "POSTED_LEDGER_AND_SUBLEDGER");
    }

    @PostMapping("/{accountId}/activate")
    public CustomerAccountResponse activate(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.activate(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/freeze")
    public CustomerAccountResponse freeze(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.freeze(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/reactivate")
    public CustomerAccountResponse reactivate(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.reactivate(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/close")
    public CustomerAccountResponse close(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.close(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/ledger-mappings")
    public ResponseEntity<com.example.platform.accounts.domain.CustomerAccountLedgerMappingRecord> configureLedgerMapping(
            @Valid @RequestBody CustomerAccountLedgerMappingRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(mappings.configure(
                request.accountType(), request.currencyCode(), request.ledgerControlAccountId()));
    }
}
