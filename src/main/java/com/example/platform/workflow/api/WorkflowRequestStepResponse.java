package com.example.platform.workflow.api;

import java.time.Instant;
import java.util.UUID;

import com.example.platform.workflow.domain.WorkflowRequestStepRecord;
import com.example.platform.workflow.domain.WorkflowStepStatus;

public record WorkflowRequestStepResponse(
        int stepOrder,
        String requiredAuthority,
        WorkflowStepStatus status,
        UUID approverUserId,
        Instant decisionAt,
        String decisionReasonCode) {

    public static WorkflowRequestStepResponse from(WorkflowRequestStepRecord step) {
        return new WorkflowRequestStepResponse(step.stepOrder(), step.requiredAuthority(), step.status(),
                step.approverUserId(), step.decisionAt(), step.decisionReasonCode());
    }
}
