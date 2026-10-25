package com.example.platform.interest.api;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;

public record CalculateInterestAccrualRequest(@NotNull LocalDate periodStart, @NotNull LocalDate periodEnd) {
}
