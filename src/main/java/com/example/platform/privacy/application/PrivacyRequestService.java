package com.example.platform.privacy.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.api.DispositionEligibilityResponse;
import com.example.platform.privacy.api.PrivacyRequestCreate;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.privacy.domain.PrivacyDataCategory;
import com.example.platform.privacy.domain.PrivacyDataRequestRecord;
import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyException;
import com.example.platform.privacy.domain.PrivacyRequestStatus;
import com.example.platform.privacy.domain.PrivacyRequestType;
import com.example.platform.privacy.domain.PrivacyRetentionMode;
import com.example.platform.privacy.domain.PrivacyRetentionPolicy;
import com.example.platform.privacy.persistence.PrivacyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PrivacyRequestService {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private static final int MAX_PAGE = 100_000;
    private static final int MAX_SIZE = 100;

    private final PrivacyRepository repository;
    private final AuditEventService auditEvents;
    private final PrivacyAuthorizationPolicy privacy;

    public PrivacyRequestService(PrivacyRepository repository, AuditEventService auditEvents,
            PrivacyAuthorizationPolicy privacy) {
        this.repository = repository;
        this.auditEvents = auditEvents;
        this.privacy = privacy;
    }

    @Transactional
    public PrivacyDataRequestRecord create(PrivacyRequestCreate command) {
        UUID actor = requireAuthority("privacy:requests:create");
        if (command == null || command.requestType() == null || command.resourceType() == null
                || !CODE.matcher(command.resourceType()).matches() || !CODE.matcher(command.reasonCode()).matches()) {
            throw badRequest("PRIVACY_REQUEST_INVALID", "error.privacy.request_invalid");
        }
        PrivacyDataCategory category = repository.findCategory(command.resourceType())
                .filter(PrivacyDataCategory::active)
                .orElseThrow(() -> notFound("PRIVACY_CATEGORY_NOT_FOUND", "error.privacy.category_not_found"));
        requireClassificationAccess(category.categoryCode());
        UUID subjectUserId = repository.findSubjectOwner(category.categoryCode(), command.resourceId(), actor)
                .orElseThrow(() -> new AccessDeniedException("Privacy requests may only target data controlled by the requester"));
        Instant now = Instant.now();
        PrivacyDataRequestRecord request = new PrivacyDataRequestRecord(UUID.randomUUID(), command.requestType(),
                category.categoryCode(), category.categoryCode(), command.resourceId(), subjectUserId, actor,
                command.reasonCode(), PrivacyRequestStatus.PENDING, now, null, null, null, null, null, null);
        repository.insertRequest(request);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.DATA_REQUEST_CREATED", "PRIVACY",
                request.requestId(), "PRIVACY_DATA_REQUEST", request.requestId(), null, null, "PENDING",
                AuditOutcome.SUCCESS, command.reasonCode(), command.requestType().name()));
        return repository.findRequest(request.requestId(), false).orElseThrow();
    }

    @Transactional(readOnly = true)
    public PrivacyRequestPage list(PrivacyRequestStatus status, int page, int size) {
        UUID actor = requireActor();
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_SIZE) {
            throw badRequest("PRIVACY_QUERY_INVALID", "error.privacy.query_invalid");
        }
        boolean readAny = hasAuthority("privacy:requests:read:any");
        if (!readAny && !hasAuthority("privacy:requests:create")) {
            throw new AccessDeniedException("The privacy request list is not visible to this identity");
        }
        List<String> allowedCategories = privacy.accessibleCategoryCodes(
                SecurityContextHolder.getContext().getAuthentication());
        List<PrivacyDataRequestRecord> requests = repository.listRequests(actor, readAny, status, page, size,
                allowedCategories);
        long total = repository.countRequests(actor, readAny, status, allowedCategories);
        return new PrivacyRequestPage(requests, total, page, size);
    }

    @Transactional(readOnly = true)
    public PrivacyDataRequestRecord get(UUID requestId) {
        UUID actor = requireActor();
        PrivacyDataRequestRecord request = repository.findRequest(requestId, false)
                .orElseThrow(() -> notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found"));
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), request.categoryCode())) {
            throw notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found");
        }
        if (!isVisible(request, actor) && !hasAuthority("privacy:requests:read:any")) {
            throw notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found");
        }
        return request;
    }

    @Transactional
    public PrivacyDataRequestRecord decide(UUID requestId, boolean approve, String reasonCode) {
        UUID actor = requireAuthority("privacy:requests:review");
        requireCode(reasonCode, "PRIVACY_DECISION_INVALID", "error.privacy.decision_invalid");
        PrivacyDataRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found"));
        requireClassificationAccess(request.categoryCode());
        if (request.status() != PrivacyRequestStatus.PENDING) {
            throw conflict("PRIVACY_REQUEST_NOT_PENDING", "error.privacy.request_not_pending");
        }
        if (actor.equals(request.requestedByUserId()) || actor.equals(request.subjectUserId())) {
            throw new AccessDeniedException("A privacy request subject cannot review their own request");
        }
        PrivacyRequestStatus next = approve ? PrivacyRequestStatus.APPROVED : PrivacyRequestStatus.REJECTED;
        if (repository.decideRequest(requestId, next, actor, Instant.now(), reasonCode) != 1) {
            throw conflict("PRIVACY_REQUEST_NOT_PENDING", "error.privacy.request_not_pending");
        }
        auditEvents.record(AuditEventDraft.user(actor,
                approve ? "PRIVACY.DATA_REQUEST_APPROVED" : "PRIVACY.DATA_REQUEST_REJECTED", "PRIVACY",
                requestId, "PRIVACY_DATA_REQUEST", requestId, null, "PENDING", next.name(),
                approve ? AuditOutcome.SUCCESS : AuditOutcome.REJECTED, reasonCode, next.name()));
        return repository.findRequest(requestId, false).orElseThrow();
    }

    @Transactional
    public PrivacyDataRequestRecord cancel(UUID requestId, String reasonCode) {
        UUID actor = requireActor();
        requireCode(reasonCode, "PRIVACY_REQUEST_INVALID", "error.privacy.request_invalid");
        PrivacyDataRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found"));
        requireClassificationAccess(request.categoryCode());
        if (!actor.equals(request.requestedByUserId())) {
            throw notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found");
        }
        if (request.status() != PrivacyRequestStatus.PENDING
                || repository.cancelRequest(requestId, actor) != 1) {
            throw conflict("PRIVACY_REQUEST_NOT_PENDING", "error.privacy.request_not_pending");
        }
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.DATA_REQUEST_CANCELLED", "PRIVACY",
                requestId, "PRIVACY_DATA_REQUEST", requestId, null, "PENDING", "CANCELLED",
                AuditOutcome.SUCCESS, reasonCode, "REQUEST_CANCELLED"));
        return repository.findRequest(requestId, false).orElseThrow();
    }

    @Transactional
    public PrivacyDataRequestRecord recordExternalFulfilment(UUID requestId, String fulfillmentCode) {
        UUID actor = requireAuthority("privacy:requests:fulfill");
        requireCode(fulfillmentCode, "PRIVACY_REQUEST_INVALID", "error.privacy.request_invalid");
        PrivacyDataRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found"));
        requireClassificationAccess(request.categoryCode());
        if (request.status() != PrivacyRequestStatus.APPROVED) {
            throw conflict("PRIVACY_REQUEST_NOT_APPROVED", "error.privacy.request_not_approved");
        }
        if (request.requestType() == PrivacyRequestType.ERASURE
                || request.requestType() == PrivacyRequestType.ANONYMIZATION) {
            throw conflict("PRIVACY_DESTRUCTIVE_EXECUTOR_UNAVAILABLE", "error.privacy.disposition_executor_unavailable");
        }
        if (repository.fulfillRequest(requestId, actor, Instant.now(), fulfillmentCode) != 1) {
            throw conflict("PRIVACY_REQUEST_NOT_APPROVED", "error.privacy.request_not_approved");
        }
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.DATA_REQUEST_FULFILLED", "PRIVACY",
                requestId, "PRIVACY_DATA_REQUEST", requestId, null, "APPROVED", "FULFILLED",
                AuditOutcome.SUCCESS, fulfillmentCode, "EXTERNAL_DOMAIN_FULFILMENT_RECORDED"));
        return repository.findRequest(requestId, false).orElseThrow();
    }

    @Transactional
    public DispositionEligibilityResponse checkDisposition(UUID requestId) {
        UUID actor = requireAnyAuthority("privacy:requests:review", "privacy:requests:fulfill");
        PrivacyDataRequestRecord request = repository.findRequest(requestId, true)
                .orElseThrow(() -> notFound("PRIVACY_REQUEST_NOT_FOUND", "error.privacy.request_not_found"));
        requireClassificationAccess(request.categoryCode());
        String outcome = evaluateDisposition(request);
        boolean eligible = "ELIGIBLE_FOR_CONTROLLED_REVIEW".equals(outcome);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.DISPOSITION_EVALUATED", "PRIVACY",
                requestId, "PRIVACY_DATA_REQUEST", requestId, null, request.status().name(),
                eligible ? "ELIGIBLE" : "BLOCKED", eligible ? AuditOutcome.SUCCESS : AuditOutcome.DENIED,
                outcome, "NO_DESTRUCTIVE_ACTION_EXECUTED"));
        return new DispositionEligibilityResponse(requestId, eligible, outcome, false);
    }

    private String evaluateDisposition(PrivacyDataRequestRecord request) {
        if (request.status() != PrivacyRequestStatus.APPROVED) {
            return "REQUEST_NOT_APPROVED";
        }
        if (request.requestType() != PrivacyRequestType.ERASURE
                && request.requestType() != PrivacyRequestType.ANONYMIZATION) {
            return "NOT_A_DISPOSITION_REQUEST";
        }
        PrivacyDataCategory category = repository.findCategory(request.categoryCode()).orElse(null);
        if (category == null || category.protectedFromDisposition()) {
            return "PROTECTED_RECORD";
        }
        if (repository.hasActiveHold(request.categoryCode(), request.resourceType(),
                request.resourceId(), request.subjectUserId())) {
            return "LEGAL_HOLD_ACTIVE";
        }
        PrivacyRetentionPolicy policy = repository.findActivePolicy(request.categoryCode()).orElse(null);
        if (policy == null) {
            return "POLICY_NOT_APPROVED";
        }
        PrivacyDispositionAction expected = request.requestType() == PrivacyRequestType.ERASURE
                ? PrivacyDispositionAction.ERASURE : PrivacyDispositionAction.ANONYMIZATION;
        if (policy.dispositionAction() != expected) {
            return "DISPOSITION_NOT_AUTHORIZED_BY_POLICY";
        }
        if (policy.retentionMode() != PrivacyRetentionMode.TIME_BOUND || policy.retentionDays() == null) {
            return "MANUAL_LEGAL_REVIEW_REQUIRED";
        }
        Instant createdAt = repository.findResourceCreatedAt(request.resourceType(), request.resourceId()).orElse(null);
        if (createdAt == null) {
            return "SUBJECT_NOT_FOUND";
        }
        Instant eligibleAt = createdAt.plus(policy.retentionDays(), ChronoUnit.DAYS);
        if (Instant.now().isBefore(eligibleAt)) {
            return "RETENTION_PERIOD_ACTIVE";
        }
        return "ELIGIBLE_FOR_CONTROLLED_REVIEW";
    }

    private boolean isVisible(PrivacyDataRequestRecord request, UUID actor) {
        return actor.equals(request.subjectUserId()) || actor.equals(request.requestedByUserId());
    }

    private UUID requireAuthority(String authority) {
        UUID actor = requireActor();
        if (!hasAuthority(authority)) {
            throw new AccessDeniedException("The required privacy request authority is missing");
        }
        return actor;
    }

    private UUID requireAnyAuthority(String first, String second) {
        UUID actor = requireActor();
        if (!hasAuthority(first) && !hasAuthority(second)) {
            throw new AccessDeniedException("A privacy request decision authority is required");
        }
        return actor;
    }

    private UUID requireActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required for privacy requests");
        }
        return principal.getUserId();
    }

    private boolean hasAuthority(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private void requireClassificationAccess(String categoryCode) {
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), categoryCode)) {
            throw new AccessDeniedException("The privacy data classification does not allow access");
        }
    }

    private void requireCode(String value, String code, String key) {
        if (value == null || !CODE.matcher(value).matches()) {
            throw badRequest(code, key);
        }
    }

    private PrivacyException notFound(String code, String key) {
        return new PrivacyException(HttpStatus.NOT_FOUND, code, key);
    }

    private PrivacyException conflict(String code, String key) {
        return new PrivacyException(HttpStatus.CONFLICT, code, key);
    }

    private PrivacyException badRequest(String code, String key) {
        return new PrivacyException(HttpStatus.BAD_REQUEST, code, key);
    }

    public record PrivacyRequestPage(List<PrivacyDataRequestRecord> requests, long total, int page, int size) {
    }
}
