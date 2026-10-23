package com.example.platform.workflow.api;

import java.util.List;
import java.util.UUID;

import com.example.platform.workflow.domain.WorkflowPolicyRecord;

public record WorkflowPolicyResponse(
        UUID policyId,
        String policyCode,
        String requestType,
        String resourceType,
        String requesterAuthority,
        int defaultExpiryMinutes,
        boolean enabled,
        List<String> approvalAuthorities) {

    public WorkflowPolicyResponse {
        approvalAuthorities = List.copyOf(approvalAuthorities);
    }

    public static WorkflowPolicyResponse from(WorkflowPolicyRecord policy) {
        return new WorkflowPolicyResponse(policy.policyId(), policy.policyCode(), policy.requestType(),
                policy.resourceType(), policy.requesterAuthority(), policy.defaultExpiryMinutes(), policy.enabled(),
                policy.steps().stream().map(step -> step.approverAuthority()).toList());
    }
}
