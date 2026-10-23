package com.example.platform.workflow.domain;

import java.util.List;
import java.util.UUID;

public record WorkflowPolicyRecord(
        UUID policyId,
        String policyCode,
        String requestType,
        String resourceType,
        String requesterAuthority,
        int defaultExpiryMinutes,
        boolean enabled,
        List<WorkflowPolicyStepRecord> steps) {

    public WorkflowPolicyRecord {
        steps = List.copyOf(steps);
    }
}
