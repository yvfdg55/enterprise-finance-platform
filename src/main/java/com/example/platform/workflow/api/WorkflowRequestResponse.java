package com.example.platform.workflow.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.platform.workflow.domain.WorkflowRequestRecord;
import com.example.platform.workflow.domain.WorkflowRequestStepRecord;
import com.example.platform.workflow.domain.WorkflowRequestStatus;

public record WorkflowRequestResponse(
        UUID requestId,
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
        String cancellationReasonCode,
        List<WorkflowRequestStepResponse> approvalSteps) {

    public WorkflowRequestResponse {
        approvalSteps = List.copyOf(approvalSteps);
    }

    public static WorkflowRequestResponse from(
            WorkflowRequestRecord request, List<WorkflowRequestStepRecord> steps) {
        return new WorkflowRequestResponse(request.requestId(), request.policyCode(), request.requestType(),
                request.resourceType(), request.resourceId(), request.ownerUserId(), request.createdByUserId(),
                request.reasonCode(), request.status(), request.currentStep(), request.createdAt(),
                request.expiresAt(), request.decisionByUserId(), request.decisionAt(),
                request.decisionReasonCode(), request.cancelledByUserId(), request.cancelledAt(),
                request.cancellationReasonCode(), steps.stream().map(WorkflowRequestStepResponse::from).toList());
    }
}
