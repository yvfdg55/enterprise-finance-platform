package com.example.platform.loan.api;
import java.math.BigDecimal;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
public record CollectLoanInstallmentRequest(@NotNull @Positive BigDecimal amount, @NotBlank String idempotencyKey) { }
