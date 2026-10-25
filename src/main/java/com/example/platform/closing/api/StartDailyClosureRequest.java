package com.example.platform.closing.api;

import java.time.LocalDate;

import jakarta.validation.constraints.NotNull;

public record StartDailyClosureRequest(@NotNull LocalDate businessDate) {}
