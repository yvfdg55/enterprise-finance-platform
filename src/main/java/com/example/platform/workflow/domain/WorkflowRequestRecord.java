package com.example.platform.workflow.domain;

import java.time.Instant;
import java.util.UUID;

public record WorkflowRequestRecord(
        UUID requestId,
        UUID policyId,
        String policyCode,
        String requestType,
        String resourceType,
        UUID resourceId,
        UUID ownerUserId,
        UUID createdByUserId,
        String reasonCode,
        WorkflowRequestStatus status,
        int currentStep,
        Instant createdAt,
        Instant expiresAt,
        UUID decisionByUserId,
        Instant decisionAt,
        String decisionReasonCode,
        UUID cancelledByUserId,
        Instant cancelledAt,
        String cancellationReasonCode) { }
