package com.example.platform.deposit.api;

import java.util.UUID;

import com.example.platform.deposit.application.OpenTermDepositCommand;
import com.example.platform.deposit.application.TermDepositService;
import com.example.platform.workflow.api.WorkflowRequestResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/deposits/term")
public class TermDepositController {
    private final TermDepositService deposits;

    public TermDepositController(TermDepositService deposits) { this.deposits = deposits; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TermDepositResponse open(@Valid @RequestBody OpenTermDepositRequest request) {
        var deposit = deposits.open(new OpenTermDepositCommand(request.customerAccountId(), request.rateVersionId(),
                request.principalAmount(), request.termDays(), request.idempotencyKey()));
        return TermDepositResponse.from(deposit, deposits.projectedInterest(deposit));
    }

    @GetMapping("/{depositId}")
    public TermDepositResponse get(@PathVariable UUID depositId) {
        var deposit = deposits.get(depositId);
        return TermDepositResponse.from(deposit, deposits.projectedInterest(deposit));
    }

    @PostMapping("/{depositId}/fund")
    public TermDepositResponse fund(@PathVariable UUID depositId,
            @RequestParam String idempotencyKey) {
        var deposit = deposits.fund(depositId, idempotencyKey);
        return TermDepositResponse.from(deposit, deposits.projectedInterest(deposit));
    }

    @PostMapping("/{depositId}/mature")
    public TermDepositResponse mature(@PathVariable UUID depositId,
            @RequestParam String idempotencyKey) {
        var deposit = deposits.mature(depositId, idempotencyKey);
        return TermDepositResponse.from(deposit, deposits.projectedInterest(deposit));
    }

    @PostMapping("/{depositId}/close-early")
    public WorkflowRequestResponse requestEarlyClose(@PathVariable UUID depositId,
            @RequestParam String reasonCode) {
        return deposits.requestEarlyClose(depositId, reasonCode);
    }

    @PostMapping("/{depositId}/close-early/execute")
    public TermDepositResponse executeEarlyClose(@PathVariable UUID depositId,
            @RequestParam UUID workflowRequestId, @RequestParam String idempotencyKey) {
        var deposit = deposits.closeEarly(depositId, workflowRequestId, idempotencyKey);
        return TermDepositResponse.from(deposit, deposits.projectedInterest(deposit));
    }
}
