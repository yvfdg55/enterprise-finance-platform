package com.example.platform.workflow.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.domain.IdentityUserStatus;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.api.WorkflowRequestResponse;
import com.example.platform.workflow.api.WorkflowRequestStepResponse;
import com.example.platform.workflow.domain.WorkflowException;
import com.example.platform.workflow.domain.WorkflowPolicyRecord;
import com.example.platform.workflow.domain.WorkflowPolicyStepRecord;
import com.example.platform.workflow.domain.WorkflowRequestRecord;
import com.example.platform.workflow.domain.WorkflowRequestStatus;
import com.example.platform.workflow.domain.WorkflowStepStatus;
import com.example.platform.workflow.persistence.WorkflowRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkflowService {

    private static final Pattern REASON_CODE = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private static final int MAX_PAGE = 100_000;
    private static final int MAX_SIZE = 100;

    private final WorkflowRepository repository;
    private final IdentityUserRepository users;
    private final AuditEventService auditEvents;
    private final PrivacyAuthorizationPolicy privacy;

    public WorkflowService(WorkflowRepository repository,
            IdentityUserRepository users,
            AuditEventService auditEvents,
            PrivacyAuthorizationPolicy privacy) {
        this.repository = repository;
        this.users = users;
        this.auditEvents = auditEvents;
        this.privacy = privacy;
    }

    @Transactional
    public WorkflowRequestResponse create(CreateWorkflowRequest command) {
        IdentityPrincipal actor = requireActor();
        requireWorkflowPrivacyAccess();
        if (command.reasonCode() == null || !REASON_CODE.matcher(command.reasonCode()).matches()) {
            throw badRequest("WORKFLOW_REQUEST_INVALID", "error.workflow.request_invalid");
        }
        WorkflowPolicyRecord policy = repository.findPolicy(command.policyCode())
                .filter(WorkflowPolicyRecord::enabled)
                .orElseThrow(() -> notFound("WORKFLOW_POLICY_NOT_FOUND", "error.workflow.policy_not_found"));
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!hasAuthority(authentication, policy.requesterAuthority())) {
            throw new AccessDeniedException("The workflow policy does not permit this requester");
        }
        UUID ownerId = command.ownerUserId() == null ? actor.getUserId() : command.ownerUserId();
        if (!ownerId.equals(actor.getUserId()) && !hasAuthority(authentication, "workflow:requests:create:any")) {
            throw new AccessDeniedException("Creating a workflow request for another owner is not permitted");
        }
        boolean ownerIsActive = users.findById(ownerId)
                .filter(user -> user.getStatus() == IdentityUserStatus.ACTIVE).isPresent();
        if (!ownerIsActive) {
            throw notFound("WORKFLOW_OWNER_NOT_FOUND", "error.workflow.owner_not_found");
        }
        int expiryMinutes = command.expiresInMinutes() == null
                ? policy.defaultExpiryMinutes() : command.expiresInMinutes();
        if (expiryMinutes < 1 || expiryMinutes > policy.defaultExpiryMinutes()) {
            throw badRequest("WORKFLOW_EXPIRY_INVALID", "error.workflow.expiry_invalid");
        }
        Instant now = Instant.now();
        UUID requestId = UUID.randomUUID();
        WorkflowRequestRecord request = new WorkflowRequestRecord(requestId, policy.policyId(), policy.policyCode(),
                policy.requestType(), policy.resourceType(), command.resourceId(), ownerId, actor.getUserId(),
                command.reasonCode(), WorkflowRequestStatus.PENDING, 1, now,
                now.plusSeconds(expiryMinutes * 60L), null, null, null, null, null, null);
        repository.insertRequest(request);
        repository.insertRequestSteps(requestId, policy.steps());
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "WORKFLOW.REQUEST_CREATED", "WORKFLOW",
                requestId, "WORKFLOW_REQUEST", requestId, null, null, null,
                AuditOutcome.SUCCESS, command.reasonCode(), "REQUEST_CREATED"));
        return response(repository.findRequest(requestId, false).orElseThrow());
    }

    @Transactional(readOnly = true)
    public WorkflowRequestResponse get(UUID requestId) {
        requireWorkflowPrivacyAccess();
        WorkflowRequestRecord request = repository.findRequest(requestId, false)
                .orElseThrow(() -> notFound("WORKFLOW_REQUEST_NOT_FOUND", "error.workflow.request_not_found"));
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = requireActor();
        if (!canRead(request, authentication, actor.getUserId())) {
            throw new AccessDeniedException("The workflow request is not visible to this identity");
        }
        return response(request);
    }

    /** Internal authorization bridge. Callers must still scope the request to an exact resource. */
    @Transactional(readOnly = true)
    public boolean isApprovedForResource(UUID requestId, String requestType, String resourceType, UUID resourceId) {
        if (requestId == null || requestType == null || resourceType == null || resourceId == null) {
            return false;
        }
        return repository.findRequest(requestId, false).map(request ->
                request.status() == WorkflowRequestStatus.APPROVED
                        && request.requestType().equals(requestType)
                        && request.resourceType().equals(resourceType)
                        && resourceId.equals(request.resourceId())).orElse(false);
    }

    @Transactional(readOnly = true)
    public WorkflowRequestSearchPage list(WorkflowRequestStatus status, int page, int size) {
        IdentityPrincipal actor = requireActor();
        requireWorkflowPrivacyAccess();
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_SIZE) {
            throw badRequest("WORKFLOW_QUERY_INVALID", "error.workflow.query_invalid");
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean readAny = hasAuthority(authentication, "workflow:requests:read:any");
        List<String> authorities = authentication.getAuthorities().stream()
                .map(granted -> granted.getAuthority()).distinct().toList();
        List<WorkflowRequestRecord> requests = repository.listVisible(
                actor.getUserId(), readAny, authorities, status, page, size);
        List<WorkflowRequestResponse> results = requests.stream().map(this::response).toList();
        long total = repository.countVisible(actor.getUserId(), readAny, authorities, status);
        return new WorkflowRequestSearchPage(results, total, page, size);
    }

    @Transactional
    public WorkflowRequestResponse approve(UUID requestId, String reasonCode) {
        return decide(requestId, reasonCode, true);
    }

    @Transactional
    public WorkflowRequestResponse reject(UUID requestId, String reasonCode) {
        return decide(requestId, reasonCode, false);
    }

    @Transactional
    public WorkflowRequestResponse cancel(UUID requestId, String reasonCode) {
        IdentityPrincipal actor = requireActor();
        requireWorkflowPrivacyAccess();
        requireReason(reasonCode);
        WorkflowRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("WORKFLOW_REQUEST_NOT_FOUND", "error.workflow.request_not_found"));
        if (request.status() != WorkflowRequestStatus.PENDING || isExpired(request, Instant.now())) {
            throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!request.createdByUserId().equals(actor.getUserId())
                && !hasAuthority(authentication, "workflow:requests:cancel:any")) {
            throw new AccessDeniedException("Only the request creator or an authorized operator may cancel it");
        }
        Instant now = Instant.now();
        if (repository.cancelRequest(requestId, actor.getUserId(), now, reasonCode) != 1) {
            throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
        }
        repository.cancelPendingSteps(requestId);
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "WORKFLOW.REQUEST_CANCELLED", "WORKFLOW",
                requestId, "WORKFLOW_REQUEST", requestId, null, "PENDING", "CANCELLED",
                AuditOutcome.SUCCESS, reasonCode, "REQUEST_CANCELLED"));
        return response(repository.findRequest(requestId, false).orElseThrow());
    }

    @Transactional
    public int expireDueRequests() {
        Instant now = Instant.now();
        List<WorkflowRequestRecord> expired = repository.lockExpired(now, 100);
        int changed = 0;
        for (WorkflowRequestRecord request : expired) {
            if (repository.expireRequest(request.requestId(), now) == 1) {
                repository.cancelPendingSteps(request.requestId());
                auditEvents.record(AuditEventDraft.system("WORKFLOW.REQUEST_EXPIRED", "WORKFLOW_EXPIRY",
                        request.requestId(), "WORKFLOW_REQUEST", request.requestId(), null,
                        "PENDING", "CANCELLED", AuditOutcome.SUCCESS, "EXPIRED", "REQUEST_EXPIRED", null));
                changed++;
            }
        }
        return changed;
    }

    private WorkflowRequestResponse decide(UUID requestId, String reasonCode, boolean approve) {
        IdentityPrincipal actor = requireActor();
        requireWorkflowPrivacyAccess();
        requireReason(reasonCode);
        WorkflowRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("WORKFLOW_REQUEST_NOT_FOUND", "error.workflow.request_not_found"));
        if (request.status() != WorkflowRequestStatus.PENDING) {
            throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
        }
        if (isExpired(request, Instant.now())) {
            throw conflict("WORKFLOW_REQUEST_EXPIRED", "error.workflow.request_expired");
        }
        UUID actorId = actor.getUserId();
        if (request.createdByUserId().equals(actorId) || request.ownerUserId().equals(actorId)) {
            recordDeniedDecision(request, actorId, "SELF_APPROVAL_BLOCKED");
            throw new AccessDeniedException("The requester and resource owner cannot approve their own request");
        }
        List<com.example.platform.workflow.domain.WorkflowRequestStepRecord> steps =
                repository.findRequestSteps(requestId);
        var current = steps.stream().filter(step -> step.stepOrder() == request.currentStep()
                && step.status() == WorkflowStepStatus.PENDING).findFirst()
                .orElseThrow(() -> conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending"));
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!hasAuthority(authentication, current.requiredAuthority())) {
            recordDeniedDecision(request, actorId, "APPROVAL_PERMISSION_MISSING");
            throw new AccessDeniedException("The current approval authority is required");
        }
        if (repository.hasApproverActed(requestId, actorId)) {
            recordDeniedDecision(request, actorId, "APPROVER_ALREADY_ACTED");
            throw new AccessDeniedException("An approver cannot decide more than one level of the same request");
        }
        Instant now = Instant.now();
        if (approve) {
            if (repository.approveStep(requestId, request.currentStep(), actorId, now, reasonCode) != 1) {
                throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
            }
            if (request.currentStep() < steps.size()) {
                repository.advanceRequest(requestId, request.currentStep() + 1);
                auditEvents.record(AuditEventDraft.user(actorId, "WORKFLOW.APPROVAL_STEP_APPROVED", "WORKFLOW",
                        requestId, "WORKFLOW_REQUEST", requestId, null, "PENDING", "PENDING",
                        AuditOutcome.SUCCESS, reasonCode, "STEP_APPROVED"));
            } else {
                if (repository.finishDecision(requestId, WorkflowRequestStatus.APPROVED, actorId, now, reasonCode) != 1) {
                    throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
                }
                auditEvents.record(AuditEventDraft.user(actorId, "WORKFLOW.REQUEST_APPROVED", "WORKFLOW",
                        requestId, "WORKFLOW_REQUEST", requestId, null, "PENDING", "APPROVED",
                        AuditOutcome.SUCCESS, reasonCode, "REQUEST_APPROVED"));
            }
        } else {
            if (repository.rejectStep(requestId, request.currentStep(), actorId, now, reasonCode) != 1
                    || repository.finishDecision(requestId, WorkflowRequestStatus.REJECTED, actorId, now, reasonCode) != 1) {
                throw conflict("WORKFLOW_REQUEST_NOT_PENDING", "error.workflow.request_not_pending");
            }
            repository.cancelPendingSteps(requestId);
            auditEvents.record(AuditEventDraft.user(actorId, "WORKFLOW.REQUEST_REJECTED", "WORKFLOW",
                    requestId, "WORKFLOW_REQUEST", requestId, null, "PENDING", "REJECTED",
                    AuditOutcome.REJECTED, reasonCode, "REQUEST_REJECTED"));
        }
        return response(repository.findRequest(requestId, false).orElseThrow());
    }

    private boolean canRead(WorkflowRequestRecord request, Authentication authentication, UUID actorId) {
        if (request.createdByUserId().equals(actorId) || request.ownerUserId().equals(actorId)
                || hasAuthority(authentication, "workflow:requests:read:any")) {
            return true;
        }
        if (request.status() != WorkflowRequestStatus.PENDING) {
            return false;
        }
        return repository.findRequestSteps(request.requestId()).stream()
                .filter(step -> step.stepOrder() == request.currentStep() && step.status() == WorkflowStepStatus.PENDING)
                .anyMatch(step -> hasAuthority(authentication, step.requiredAuthority()));
    }

    private WorkflowRequestResponse response(WorkflowRequestRecord request) {
        return WorkflowRequestResponse.from(request, repository.findRequestSteps(request.requestId()));
    }

    private void recordDeniedDecision(WorkflowRequestRecord request, UUID actorId, String reasonCode) {
        auditEvents.recordStandalone(AuditEventDraft.user(actorId, "WORKFLOW.DECISION_DENIED", "WORKFLOW",
                request.requestId(), "WORKFLOW_REQUEST", request.requestId(), null,
                "PENDING", "PENDING", AuditOutcome.DENIED, reasonCode, "DECISION_DENIED"));
    }

    private IdentityPrincipal requireActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required for workflow operations");
        }
        return principal;
    }

    private boolean hasAuthority(Authentication authentication, String expected) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> expected.equals(granted.getAuthority()));
    }

    private void requireWorkflowPrivacyAccess() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!privacy.mayAccess(authentication, "WORKFLOW_REQUEST")) {
            throw new AccessDeniedException("The privacy classification does not allow workflow data access");
        }
    }

    private boolean isExpired(WorkflowRequestRecord request, Instant now) {
        return !request.expiresAt().isAfter(now);
    }

    private void requireReason(String reasonCode) {
        if (reasonCode == null || !REASON_CODE.matcher(reasonCode).matches()) {
            throw badRequest("WORKFLOW_REQUEST_INVALID", "error.workflow.request_invalid");
        }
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

    private WorkflowException notFound(String code, String key, Object... ignored) {
        return notFound(code, key);
    }

    public record WorkflowRequestSearchPage(
            List<WorkflowRequestResponse> requests, long total, int page, int size) {
        public WorkflowRequestSearchPage {
            requests = List.copyOf(requests);
        }
    }
}
