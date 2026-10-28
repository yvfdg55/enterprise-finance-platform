package com.example.platform.loan.application;

import java.time.LocalDate;

public record ApproveLoanApplicationCommand(int annualInterestRateBps, int installmentCount, LocalDate firstDueDate) { }
