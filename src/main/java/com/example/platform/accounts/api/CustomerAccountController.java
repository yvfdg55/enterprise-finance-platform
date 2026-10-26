package com.example.platform.accounts.api;

import java.time.LocalDate;
import java.util.UUID;

import com.example.platform.accounts.application.CustomerAccountLedgerMappingService;
import com.example.platform.accounts.application.CustomerAccountService;
import com.example.platform.balance.application.CustomerAccountBalanceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

@RestController
@RequestMapping("/api/accounts")
@Validated
public class CustomerAccountController {

    private final CustomerAccountService accounts;
    private final CustomerAccountLedgerMappingService mappings;
    private final CustomerAccountBalanceService balances;

    public CustomerAccountController(CustomerAccountService accounts,
            CustomerAccountLedgerMappingService mappings, CustomerAccountBalanceService balances) {
        this.accounts = accounts;
        this.mappings = mappings;
        this.balances = balances;
    }

    @PostMapping
    public ResponseEntity<CustomerAccountOpeningResponse> open(
            @Valid @RequestBody OpenCustomerAccountRequest request) {
        var account = accounts.open(request.customerProfileId(), request.productId(), request.baseCurrency(),
                request.approvedWorkflowRequestId(), request.reasonCode(), request.openingBranchId());
        return ResponseEntity.status(HttpStatus.CREATED).body(new CustomerAccountOpeningResponse(
                CustomerAccountResponse.from(account), request.approvedWorkflowRequestId()));
    }

    @GetMapping("/{accountId}")
    public CustomerAccountResponse get(@PathVariable UUID accountId) {
        return CustomerAccountResponse.from(accounts.get(accountId));
    }

    @GetMapping
    public java.util.List<CustomerAccountResponse> list() {
        return accounts.listAccessible().stream().map(CustomerAccountResponse::from).toList();
    }

    @GetMapping("/{accountId}/balance")
    public CustomerAccountBalanceResponse balance(@PathVariable UUID accountId) {
        var account = accounts.get(accountId);
        var result = balances.readBalance(accountId);
        return new CustomerAccountBalanceResponse(result.accountId(), account.accountNumber(),
                result.currencyCode(), result.accountingBalance(), result.activeReservations(),
                result.overdraftLimit(), result.availableBalance(), result.calculatedAt(),
                "POSTED_LEDGER_AND_SUBLEDGER");
    }

    @GetMapping("/{accountId}/reservations")
    public java.util.List<CustomerAccountReservationResponse> reservations(@PathVariable UUID accountId) {
        return balances.readReservations(accountId).stream()
                .map(CustomerAccountReservationResponse::from).toList();
    }

    @GetMapping("/{accountId}/transactions")
    public CustomerAccountStatementResponse transactions(@PathVariable UUID accountId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String side,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return CustomerAccountStatementResponse.from(accounts.readStatement(accountId, fromDate, toDate,
                side, status, page, size));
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

    @PostMapping("/{accountId}/dormant")
    public CustomerAccountResponse dormant(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.markDormant(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/block")
    public CustomerAccountResponse block(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.block(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/unblock")
    public CustomerAccountResponse unblock(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.unblock(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/close")
    public CustomerAccountResponse close(@PathVariable UUID accountId,
            @Valid @RequestBody CustomerAccountActionRequest request) {
        return CustomerAccountResponse.from(accounts.close(accountId,
                request.approvedWorkflowRequestId(), request.reasonCode()));
    }

    @PostMapping("/{accountId}/current-branch")
    public CustomerAccountResponse changeCurrentBranch(@PathVariable UUID accountId,
            @Valid @RequestBody ChangeCustomerAccountBranchRequest request) {
        return CustomerAccountResponse.from(accounts.changeCurrentBranch(accountId,
                request.currentBranchId(), request.reasonCode()));
    }

    @PostMapping("/ledger-mappings")
    public ResponseEntity<com.example.platform.accounts.domain.CustomerAccountLedgerMappingRecord> configureLedgerMapping(
            @Valid @RequestBody CustomerAccountLedgerMappingRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(mappings.configure(
                request.accountType(), request.currencyCode(), request.ledgerControlAccountId()));
    }
}
