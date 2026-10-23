package com.example.platform.workflow.api;

import java.util.List;
import java.util.UUID;

import com.example.platform.workflow.application.WorkflowPolicyService;
import com.example.platform.workflow.application.WorkflowService;
import com.example.platform.workflow.domain.WorkflowRequestStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/workflows")
@Validated
public class WorkflowController {

    private final WorkflowService workflows;
    private final WorkflowPolicyService policies;

    public WorkflowController(WorkflowService workflows, WorkflowPolicyService policies) {
        this.workflows = workflows;
        this.policies = policies;
    }

    @GetMapping("/policies/available")
    public List<WorkflowPolicyResponse> listAvailablePolicies() {
        return policies.listAvailablePolicies().stream().map(WorkflowPolicyResponse::from).toList();
    }

    @GetMapping("/policies")
    public List<WorkflowPolicyResponse> listPolicies() {
        return policies.listPolicies().stream().map(WorkflowPolicyResponse::from).toList();
    }

    @PostMapping("/policies")
    public ResponseEntity<WorkflowPolicyResponse> createPolicy(
            @Valid @RequestBody WorkflowPolicyDefinitionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(WorkflowPolicyResponse.from(policies.createPolicy(request)));
    }

    @PutMapping("/policies/{policyCode}")
    public WorkflowPolicyResponse updatePolicy(
            @PathVariable String policyCode,
            @Valid @RequestBody WorkflowPolicyDefinitionRequest request) {
        return WorkflowPolicyResponse.from(policies.updatePolicy(policyCode, request));
    }

    @PostMapping("/requests")
    public ResponseEntity<WorkflowRequestResponse> createRequest(@Valid @RequestBody CreateWorkflowRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(workflows.create(request));
    }

    @GetMapping("/requests")
    public WorkflowRequestSearchResponse listRequests(
            @RequestParam(required = false) WorkflowRequestStatus status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        var result = workflows.list(status, page, size);
        return new WorkflowRequestSearchResponse(result.requests(), result.total(), result.page(), result.size());
    }

    @GetMapping("/requests/{requestId}")
    public WorkflowRequestResponse getRequest(@PathVariable UUID requestId) {
        return workflows.get(requestId);
    }

    @PostMapping("/requests/{requestId}/approve")
    public WorkflowRequestResponse approve(
            @PathVariable UUID requestId, @Valid @RequestBody WorkflowDecisionRequest request) {
        return workflows.approve(requestId, request.reasonCode());
    }

    @PostMapping("/requests/{requestId}/reject")
    public WorkflowRequestResponse reject(
            @PathVariable UUID requestId, @Valid @RequestBody WorkflowDecisionRequest request) {
        return workflows.reject(requestId, request.reasonCode());
    }

    @PostMapping("/requests/{requestId}/cancel")
    public WorkflowRequestResponse cancel(
            @PathVariable UUID requestId, @Valid @RequestBody WorkflowDecisionRequest request) {
        return workflows.cancel(requestId, request.reasonCode());
    }
}
