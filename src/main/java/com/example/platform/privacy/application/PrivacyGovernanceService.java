package com.example.platform.privacy.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.api.LegalHoldRequest;
import com.example.platform.privacy.api.RetentionPolicyProposalRequest;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.privacy.domain.DataClassification;
import com.example.platform.privacy.domain.PrivacyDataCategory;
import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyException;
import com.example.platform.privacy.domain.PrivacyLegalHoldRecord;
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
public class PrivacyGovernanceService {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private static final Pattern REFERENCE = Pattern.compile("[A-Z0-9][A-Z0-9._:/-]{0,127}");
    private final PrivacyRepository repository;
    private final AuditEventService auditEvents;
    private final PrivacyAuthorizationPolicy privacy;

    public PrivacyGovernanceService(PrivacyRepository repository, AuditEventService auditEvents,
            PrivacyAuthorizationPolicy privacy) {
        this.repository = repository;
        this.auditEvents = auditEvents;
        this.privacy = privacy;
    }

    @Transactional(readOnly = true)
    public List<PrivacyDataCategory> listCategories() {
        requireAuthority("privacy:classification:manage");
        return repository.listCategories();
    }

    @Transactional
    public PrivacyDataCategory updateClassification(String categoryCode, DataClassification classification) {
        UUID actor = requireAuthority("privacy:classification:manage");
        if (classification == null) {
            throw badRequest("PRIVACY_CLASSIFICATION_INVALID", "error.privacy.classification_invalid");
        }
        PrivacyDataCategory current = repository.findCategory(categoryCode).filter(PrivacyDataCategory::active)
                .orElseThrow(() -> notFound("PRIVACY_CATEGORY_NOT_FOUND", "error.privacy.category_not_found"));
        if (classification.ordinal() < current.classification().ordinal()) {
            throw conflict("PRIVACY_CLASSIFICATION_DOWNGRADE_REQUIRES_REVIEW",
                    "error.privacy.classification_downgrade_requires_review");
        }
        if (current.classification() != classification) {
            if (repository.updateClassification(categoryCode, classification) != 1) {
                throw notFound("PRIVACY_CATEGORY_NOT_FOUND", "error.privacy.category_not_found");
            }
            auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.CLASSIFICATION_CHANGED", "PRIVACY",
                    null, "DATA_CATEGORY", null, null, current.classification().name(), classification.name(),
                    AuditOutcome.SUCCESS, "CLASSIFICATION_UPDATE", "CLASSIFICATION_UPDATED"));
        }
        return repository.findCategory(categoryCode).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<PrivacyRetentionPolicy> listRetentionPolicies() {
        requireAnyAuthority("privacy:retention:propose", "privacy:retention:approve");
        return repository.listPolicies();
    }

    @Transactional
    public PrivacyRetentionPolicy proposeRetentionPolicy(RetentionPolicyProposalRequest request) {
        UUID actor = requireAuthority("privacy:retention:propose");
        validateProposal(request);
        PrivacyDataCategory category = repository.findCategory(request.categoryCode()).filter(PrivacyDataCategory::active)
                .orElseThrow(() -> notFound("PRIVACY_CATEGORY_NOT_FOUND", "error.privacy.category_not_found"));
        if (category.protectedFromDisposition()
                && request.dispositionAction() != PrivacyDispositionAction.RETAIN_ONLY
                && request.dispositionAction() != PrivacyDispositionAction.MANUAL_REVIEW) {
            throw badRequest("PRIVACY_PROTECTED_CATEGORY", "error.privacy.protected_category");
        }
        repository.lockCategory(category.categoryCode());
        if (repository.hasPendingPolicy(category.categoryCode())) {
            throw conflict("PRIVACY_POLICY_PENDING", "error.privacy.policy_pending");
        }
        Instant now = Instant.now();
        PrivacyRetentionPolicy policy = new PrivacyRetentionPolicy(UUID.randomUUID(), category.categoryCode(),
                repository.nextPolicyVersion(category.categoryCode()), "PENDING_APPROVAL", request.retentionMode(),
                request.retentionDays(), request.dispositionAction(), request.policyReferenceCode(), actor, now,
                null, null, request.reasonCode());
        repository.insertPolicy(policy);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.RETENTION_POLICY_PROPOSED", "PRIVACY",
                policy.policyId(), "RETENTION_POLICY", policy.policyId(), null, null, "PENDING_APPROVAL",
                AuditOutcome.SUCCESS, request.reasonCode(), "POLICY_PROPOSED"));
        return repository.findPolicy(policy.policyId(), false).orElseThrow();
    }

    @Transactional
    public PrivacyRetentionPolicy approveRetentionPolicy(UUID policyId, String reasonCode) {
        UUID actor = requireAuthority("privacy:retention:approve");
        requireCode(reasonCode, "PRIVACY_DECISION_INVALID", "error.privacy.decision_invalid");
        PrivacyRetentionPolicy pending = repository.findPolicy(policyId, true)
                .orElseThrow(() -> notFound("PRIVACY_POLICY_NOT_FOUND", "error.privacy.policy_not_found"));
        if (!"PENDING_APPROVAL".equals(pending.status())) {
            throw conflict("PRIVACY_POLICY_NOT_PENDING", "error.privacy.policy_not_pending");
        }
        if (actor.equals(pending.proposedByUserId())) {
            throw new AccessDeniedException("A retention policy proposer cannot approve the same policy");
        }
        PrivacyDataCategory category = repository.findCategory(pending.categoryCode()).orElseThrow();
        if (category.protectedFromDisposition()
                && pending.dispositionAction() != PrivacyDispositionAction.RETAIN_ONLY
                && pending.dispositionAction() != PrivacyDispositionAction.MANUAL_REVIEW) {
            throw badRequest("PRIVACY_PROTECTED_CATEGORY", "error.privacy.protected_category");
        }
        repository.supersedeActivePolicy(pending.categoryCode());
        Instant now = Instant.now();
        if (repository.approvePolicy(policyId, actor, now) != 1) {
            throw conflict("PRIVACY_POLICY_NOT_PENDING", "error.privacy.policy_not_pending");
        }
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.RETENTION_POLICY_APPROVED", "PRIVACY",
                policyId, "RETENTION_POLICY", policyId, null, "PENDING_APPROVAL", "ACTIVE",
                AuditOutcome.SUCCESS, reasonCode, "POLICY_ACTIVATED"));
        return repository.findPolicy(policyId, false).orElseThrow();
    }

    @Transactional
    public PrivacyRetentionPolicy rejectRetentionPolicy(UUID policyId, String reasonCode) {
        UUID actor = requireAuthority("privacy:retention:approve");
        requireCode(reasonCode, "PRIVACY_DECISION_INVALID", "error.privacy.decision_invalid");
        PrivacyRetentionPolicy pending = repository.findPolicy(policyId, true)
                .orElseThrow(() -> notFound("PRIVACY_POLICY_NOT_FOUND", "error.privacy.policy_not_found"));
        if (!"PENDING_APPROVAL".equals(pending.status())) {
            throw conflict("PRIVACY_POLICY_NOT_PENDING", "error.privacy.policy_not_pending");
        }
        if (actor.equals(pending.proposedByUserId())) {
            throw new AccessDeniedException("A retention policy proposer cannot reject the same policy");
        }
        repository.rejectPolicy(policyId);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.RETENTION_POLICY_REJECTED", "PRIVACY",
                policyId, "RETENTION_POLICY", policyId, null, "PENDING_APPROVAL", "REJECTED",
                AuditOutcome.REJECTED, reasonCode, "POLICY_REJECTED"));
        return repository.findPolicy(policyId, false).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<PrivacyLegalHoldRecord> listLegalHolds(boolean activeOnly) {
        requireAuthority("privacy:holds:manage");
        List<String> allowedCategories = privacy.accessibleCategoryCodes(
                SecurityContextHolder.getContext().getAuthentication());
        return repository.listHolds(activeOnly).stream()
                .filter(hold -> allowedCategories.contains(hold.categoryCode()))
                .toList();
    }

    @Transactional
    public PrivacyLegalHoldRecord placeLegalHold(LegalHoldRequest request) {
        UUID actor = requireAuthority("privacy:holds:manage");
        if (request == null) {
            throw badRequest("PRIVACY_HOLD_INVALID", "error.privacy.hold_invalid");
        }
        PrivacyDataCategory category = repository.findCategory(request.categoryCode()).filter(PrivacyDataCategory::active)
                .orElseThrow(() -> notFound("PRIVACY_CATEGORY_NOT_FOUND", "error.privacy.category_not_found"));
        requireClassificationAccess(category.categoryCode());
        if ((request.resourceType() == null) != (request.resourceId() == null)
                || (request.resourceType() != null && !request.resourceType().equals(request.categoryCode()))
                || !CODE.matcher(request.holdReasonCode()).matches()
                || !REFERENCE.matcher(request.legalReferenceCode()).matches()) {
            throw badRequest("PRIVACY_HOLD_INVALID", "error.privacy.hold_invalid");
        }
        Instant now = Instant.now();
        PrivacyLegalHoldRecord hold = new PrivacyLegalHoldRecord(UUID.randomUUID(), category.categoryCode(),
                request.resourceType(), request.resourceId(), request.subjectUserId(), request.legalReferenceCode(),
                request.holdReasonCode(), true, actor, now, null, null, null);
        repository.insertHold(hold);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.LEGAL_HOLD_PLACED", "PRIVACY",
                hold.holdId(), "LEGAL_HOLD", hold.holdId(), null, null, "ACTIVE",
                AuditOutcome.SUCCESS, request.holdReasonCode(), "LEGAL_HOLD_PLACED"));
        return hold;
    }

    @Transactional
    public PrivacyLegalHoldRecord releaseLegalHold(UUID holdId, String reasonCode) {
        UUID actor = requireAuthority("privacy:holds:manage");
        requireCode(reasonCode, "PRIVACY_HOLD_INVALID", "error.privacy.hold_invalid");
        PrivacyLegalHoldRecord hold = repository.findHold(holdId, true)
                .orElseThrow(() -> notFound("PRIVACY_HOLD_NOT_FOUND", "error.privacy.hold_not_found"));
        requireClassificationAccess(hold.categoryCode());
        if (!hold.active()) {
            throw conflict("PRIVACY_HOLD_NOT_ACTIVE", "error.privacy.hold_not_active");
        }
        Instant now = Instant.now();
        repository.clearHold(holdId, actor, now, reasonCode);
        auditEvents.record(AuditEventDraft.user(actor, "PRIVACY.LEGAL_HOLD_RELEASED", "PRIVACY",
                holdId, "LEGAL_HOLD", holdId, null, "ACTIVE", "RELEASED",
                AuditOutcome.SUCCESS, reasonCode, "LEGAL_HOLD_RELEASED"));
        return repository.findHold(holdId, false).orElseThrow();
    }

    private void validateProposal(RetentionPolicyProposalRequest request) {
        if (request.retentionMode() == null || request.dispositionAction() == null
                || request.policyReferenceCode() == null || !REFERENCE.matcher(request.policyReferenceCode()).matches()
                || !CODE.matcher(request.categoryCode()).matches() || !CODE.matcher(request.reasonCode()).matches()) {
            throw badRequest("PRIVACY_POLICY_INVALID", "error.privacy.policy_invalid");
        }
        if (request.retentionMode() == PrivacyRetentionMode.UNCONFIGURED
                || (request.retentionMode() == PrivacyRetentionMode.TIME_BOUND
                    && (request.retentionDays() == null || request.retentionDays() < 1 || request.retentionDays() > 365000))
                || (request.retentionMode() != PrivacyRetentionMode.TIME_BOUND && request.retentionDays() != null)
                || ((request.dispositionAction() == PrivacyDispositionAction.ERASURE
                    || request.dispositionAction() == PrivacyDispositionAction.ANONYMIZATION)
                    && request.retentionMode() != PrivacyRetentionMode.TIME_BOUND)) {
            throw badRequest("PRIVACY_POLICY_INVALID", "error.privacy.policy_invalid");
        }
    }

    private UUID requireAuthority(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || authentication.getAuthorities().stream().noneMatch(granted -> authority.equals(granted.getAuthority()))) {
            throw new AccessDeniedException("The required privacy governance authority is missing");
        }
        return principal.getUserId();
    }

    private void requireAnyAuthority(String first, String second) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal)
                || authentication.getAuthorities().stream().noneMatch(granted -> first.equals(granted.getAuthority())
                        || second.equals(granted.getAuthority()))) {
            throw new AccessDeniedException("A privacy governance authority is required");
        }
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
}
