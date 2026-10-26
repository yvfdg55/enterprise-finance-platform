package com.example.platform.transactionengine.api;

import java.util.UUID;

import com.example.platform.transactionengine.application.FinancialOperationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/operations")
public class FinancialOperationController {
    private final FinancialOperationService operations;

    public FinancialOperationController(FinancialOperationService operations) {
        this.operations = operations;
    }

    @GetMapping("/{operationId}")
    public FinancialOperationResponse get(@PathVariable UUID operationId) {
        return FinancialOperationResponse.from(operations.get(operationId));
    }
}
