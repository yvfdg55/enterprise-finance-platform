package com.example.platform.workflow.domain;

import java.time.Instant;
import java.util.UUID;

public record WorkflowRequestStepRecord(
        int stepOrder,
        String requiredAuthority,
        WorkflowStepStatus status,
        UUID approverUserId,
        Instant decisionAt,
        String decisionReasonCode) { }
