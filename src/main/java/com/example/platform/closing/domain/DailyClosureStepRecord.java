package com.example.platform.closing.domain;

import java.time.Instant;
import java.util.UUID;

public record DailyClosureStepRecord(UUID stepId, UUID runId, String stepCode, String status,
        int attemptCount, Instant startedAt, Instant completedAt, String failureCode, String evidence) {}
