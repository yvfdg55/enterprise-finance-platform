package com.example.platform.closing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DailyClosureRunRecord(UUID runId, LocalDate businessDate, String timezone, Instant cutoffAt,
        String status, int attemptCount, Instant startedAt, Instant completedAt, String failureCode,
        List<DailyClosureStepRecord> steps) {}
