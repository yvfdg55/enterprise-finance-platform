package com.example.platform.workflow.application;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.workflow.api.WorkflowPolicyDefinitionRequest;
import com.example.platform.workflow.domain.WorkflowException;
import com.example.platform.workflow.domain.WorkflowPolicyRecord;
import com.example.platform.workflow.domain.WorkflowPolicyStepRecord;
import com.example.platform.workflow.persistence.WorkflowRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkflowPolicyService {

    private static final Pattern AUTHORITY = Pattern.compile("[a-z][a-z0-9:_-]{0,95}");
    private final WorkflowRepository repository;
    private final IdentityPermissionRepository permissions;
    private final AuditEventService auditEvents;

    public WorkflowPolicyService(WorkflowRepository repository, IdentityPermissionRepository permissions,
            AuditEventService auditEvents) {
        this.repository = repository;
        this.permissions = permissions;
        this.auditEvents = auditEvents;
    }

    @Transactional(readOnly = true)
    public List<WorkflowPolicyRecord> listPolicies() {
        requirePolicyManager();
        return repository.listPolicies();
    }

    @Transactional(readOnly = true)
    public List<WorkflowPolicyRecord> listAvailablePolicies() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        requireIdentity(authentication);
        Set<String> authorities = authentication.getAuthorities().stream()
                .map(granted -> granted.getAuthority()).collect(java.util.stream.Collectors.toSet());
        return repository.listPolicies().stream()
                .filter(WorkflowPolicyRecord::enabled)
                .filter(policy -> authorities.contains(policy.requesterAuthority())).toList();
    }

    @Transactional
    public WorkflowPolicyRecord createPolicy(WorkflowPolicyDefinitionRequest request) {
        IdentityPrincipal actor = requirePolicyManager();
        if (repository.findPolicy(request.policyCode()).isPresent()) {
            throw conflict("WORKFLOW_POLICY_EXISTS", "error.workflow.policy_exists");
        }
        WorkflowPolicyRecord policy = toPolicy(UUID.randomUUID(), request);
        repository.insertPolicy(policy);
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "WORKFLOW.POLICY_CREATED", "WORKFLOW",
                policy.policyId(), "WORKFLOW_POLICY", policy.policyId(), null, null, null,
                AuditOutcome.SUCCESS, null, "POLICY_CREATED"));
        return policy;
    }

    @Transactional
    public WorkflowPolicyRecord updatePolicy(String policyCode, WorkflowPolicyDefinitionRequest request) {
        IdentityPrincipal actor = requirePolicyManager();
        if (!policyCode.equals(request.policyCode())) {
            throw badRequest("WORKFLOW_POLICY_CODE_MISMATCH", "error.workflow.policy_code_mismatch");
        }
        WorkflowPolicyRecord existing = repository.findPolicy(policyCode)
                .orElseThrow(() -> notFound("WORKFLOW_POLICY_NOT_FOUND", "error.workflow.policy_not_found"));
        WorkflowPolicyRecord updated = toPolicy(existing.policyId(), request);
        if (repository.updatePolicy(updated) != 1) {
            throw notFound("WORKFLOW_POLICY_NOT_FOUND", "error.workflow.policy_not_found");
        }
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "WORKFLOW.POLICY_UPDATED", "WORKFLOW",
                updated.policyId(), "WORKFLOW_POLICY", updated.policyId(), null, null, null,
                AuditOutcome.SUCCESS, null, "POLICY_UPDATED"));
        return updated;
    }

    private WorkflowPolicyRecord toPolicy(UUID id, WorkflowPolicyDefinitionRequest request) {
        List<String> authorities = request.approvalSteps().stream()
                .map(step -> step.approverAuthority()).toList();
        Set<String> unique = new HashSet<>(authorities);
        if (authorities.isEmpty() || authorities.size() > 10 || unique.size() != authorities.size()
                || authorities.stream().anyMatch(authority -> !AUTHORITY.matcher(authority).matches())
                || !AUTHORITY.matcher(request.requesterAuthority()).matches()) {
            throw badRequest("WORKFLOW_POLICY_INVALID", "error.workflow.policy_invalid");
        }
        if (permissions.findByCode(request.requesterAuthority()).isEmpty()
                || authorities.stream().anyMatch(authority -> permissions.findByCode(authority).isEmpty())) {
            throw badRequest("WORKFLOW_POLICY_AUTHORITY_UNKNOWN", "error.workflow.policy_authority_unknown");
        }
        List<WorkflowPolicyStepRecord> steps = java.util.stream.IntStream.range(0, authorities.size())
                .mapToObj(index -> new WorkflowPolicyStepRecord(index + 1, authorities.get(index))).toList();
        return new WorkflowPolicyRecord(id, request.policyCode(), request.requestType(), request.resourceType(),
                request.requesterAuthority(), request.defaultExpiryMinutes(), request.enabled(), steps);
    }

    private IdentityPrincipal requirePolicyManager() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal principal = requireIdentity(authentication);
        if (authentication.getAuthorities().stream()
                .noneMatch(authority -> "workflow:policies:manage".equals(authority.getAuthority()))) {
            throw new AccessDeniedException("Workflow policy management authority is required");
        }
        return principal;
    }

    private IdentityPrincipal requireIdentity(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required for workflow policy operations");
        }
        return principal;
    }

    private WorkflowException conflict(String code, String key) {
        return new WorkflowException(HttpStatus.CONFLICT, code, key);
    }

    private WorkflowException badRequest(String code, String key) {
        return new WorkflowException(HttpStatus.BAD_REQUEST, code, key);
    }

    private WorkflowException notFound(String code, String key) {
        return new WorkflowException(HttpStatus.NOT_FOUND, code, key);
    }
}
