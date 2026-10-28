package com.example.platform.loan.api;

import java.time.LocalDate;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ApproveLoanApplicationRequest(@Min(0) @Max(5000) int annualInterestRateBps,
        @Min(1) @Max(600) int installmentCount, @NotNull LocalDate firstDueDate) { }
