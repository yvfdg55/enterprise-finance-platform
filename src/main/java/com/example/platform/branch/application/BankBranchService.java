package com.example.platform.branch.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.branch.domain.BankBranchException;
import com.example.platform.branch.domain.BankBranchRecord;
import com.example.platform.branch.domain.BankBranchStatus;
import com.example.platform.branch.persistence.BankBranchRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BankBranchService {
    private static final String SOURCE = "BRANCHES";
    private static final String SUBJECT = "BANK_BRANCH";

    private final BankBranchRepository branches;
    private final AuditEventService auditEvents;

    public BankBranchService(BankBranchRepository branches, AuditEventService auditEvents) {
        this.branches = branches;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public BankBranchRecord create(String branchCode, String nameEn, String nameAr,
            String regionEn, String regionAr) {
        UUID actorId = requireActor("branches:create");
        validateDetails(branchCode, nameEn, nameAr, regionEn, regionAr);
        Instant now = Instant.now();
        BankBranchRecord branch = new BankBranchRecord(UUID.randomUUID(), branchCode.trim(), nameEn.trim(),
                nameAr.trim(), normalize(regionEn), normalize(regionAr), BankBranchStatus.DRAFT,
                actorId, now, now);
        try {
            branches.insert(branch);
        } catch (DataIntegrityViolationException exception) {
            throw conflict("BANK_BRANCH_CONFLICT", "error.branches.conflict");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "BANK_BRANCH.CREATED", SOURCE,
                branch.branchId(), SUBJECT, branch.branchId(), null, null, BankBranchStatus.DRAFT.name(),
                AuditOutcome.SUCCESS, "BRANCH_CREATED", "BANK_BRANCH_CREATED"));
        return branch;
    }

    @Transactional(readOnly = true)
    public BankBranchRecord get(UUID branchId) {
        requireActor("branches:read");
        return requireBranch(branchId, false);
    }

    @Transactional(readOnly = true)
    public BankBranchRecord getByCode(String branchCode) {
        requireActor("branches:read");
        if (branchCode == null || branchCode.isBlank()) {
            throw notFound();
        }
        return branches.findByCode(branchCode.trim()).orElseThrow(this::notFound);
    }

    @Transactional(readOnly = true)
    public List<BankBranchRecord> list(BankBranchStatus status) {
        requireActor("branches:read");
        return branches.findByStatus(status);
    }

    @Transactional
    public BankBranchRecord updateDetails(UUID branchId, String nameEn, String nameAr,
            String regionEn, String regionAr) {
        UUID actorId = requireActor("branches:update");
        validateText(nameEn, nameAr, regionEn, regionAr);
        BankBranchRecord current = requireBranch(branchId, true);
        if (current.status() != BankBranchStatus.DRAFT) {
            throw conflict("BANK_BRANCH_IMMUTABLE", "error.branches.immutable");
        }
        if (branches.updateDetails(branchId, nameEn.trim(), nameAr.trim(), normalize(regionEn),
                normalize(regionAr), Instant.now()) != 1) {
            throw conflict("BANK_BRANCH_STATE_INVALID", "error.branches.state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "BANK_BRANCH.DETAILS_UPDATED", SOURCE,
                branchId, SUBJECT, branchId, null, current.status().name(), current.status().name(),
                AuditOutcome.SUCCESS, "BRANCH_DETAILS_UPDATED", "BANK_BRANCH_DETAILS_UPDATED"));
        return requireBranch(branchId, false);
    }

    @Transactional
    public BankBranchRecord activate(UUID branchId) {
        return transition(branchId, BankBranchStatus.DRAFT, BankBranchStatus.ACTIVE,
                "branches:activate", "BANK_BRANCH.ACTIVATED", "BRANCH_ACTIVATED", "BANK_BRANCH_ACTIVATED");
    }

    @Transactional
    public BankBranchRecord suspend(UUID branchId) {
        return transition(branchId, BankBranchStatus.ACTIVE, BankBranchStatus.SUSPENDED,
                "branches:suspend", "BANK_BRANCH.SUSPENDED", "BRANCH_SUSPENDED", "BANK_BRANCH_SUSPENDED");
    }

    @Transactional
    public BankBranchRecord reactivate(UUID branchId) {
        return transition(branchId, BankBranchStatus.SUSPENDED, BankBranchStatus.ACTIVE,
                "branches:activate", "BANK_BRANCH.REACTIVATED", "BRANCH_REACTIVATED", "BANK_BRANCH_REACTIVATED");
    }

    @Transactional
    public BankBranchRecord close(UUID branchId) {
        UUID actorId = requireActor("branches:close");
        BankBranchRecord current = requireBranch(branchId, true);
        if (current.status() != BankBranchStatus.ACTIVE && current.status() != BankBranchStatus.SUSPENDED) {
            throw conflict("BANK_BRANCH_STATE_INVALID", "error.branches.state_invalid");
        }
        BankBranchStatus from = current.status();
        if (branches.transition(branchId, from, BankBranchStatus.CLOSED, Instant.now()) != 1) {
            throw conflict("BANK_BRANCH_STATE_INVALID", "error.branches.state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, "BANK_BRANCH.CLOSED", SOURCE, branchId, SUBJECT,
                branchId, null, from.name(), BankBranchStatus.CLOSED.name(), AuditOutcome.SUCCESS,
                "BRANCH_CLOSED", "BANK_BRANCH_CLOSED"));
        return requireBranch(branchId, false);
    }

    private BankBranchRecord transition(UUID branchId, BankBranchStatus from, BankBranchStatus to,
            String authority, String eventType, String reasonCode, String resultCode) {
        UUID actorId = requireActor(authority);
        BankBranchRecord current = requireBranch(branchId, true);
        if (current.status() != from) {
            throw conflict("BANK_BRANCH_STATE_INVALID", "error.branches.state_invalid");
        }
        if (branches.transition(branchId, from, to, Instant.now()) != 1) {
            throw conflict("BANK_BRANCH_STATE_INVALID", "error.branches.state_invalid");
        }
        auditEvents.record(AuditEventDraft.user(actorId, eventType, SOURCE, branchId, SUBJECT, branchId,
                null, from.name(), to.name(), AuditOutcome.SUCCESS, reasonCode, resultCode));
        return requireBranch(branchId, false);
    }

    private BankBranchRecord requireBranch(UUID branchId, boolean lock) {
        if (branchId == null) throw notFound();
        return branches.find(branchId, lock).orElseThrow(this::notFound);
    }

    private UUID requireActor(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getAuthorities().stream().noneMatch(a -> authority.equals(a.getAuthority()))) {
            throw new AccessDeniedException("The required bank-branch authority is missing");
        }
        Object principal = authentication.getPrincipal();
        if (!(principal instanceof com.example.platform.identity.authentication.IdentityPrincipal identity)) {
            throw new AccessDeniedException("A verified identity actor is required");
        }
        return identity.getUserId();
    }

    private void validateDetails(String code, String nameEn, String nameAr, String regionEn, String regionAr) {
        if (code == null || !code.trim().matches("[A-Z][A-Z0-9_-]{2,31}")) {
            throw badRequest("BANK_BRANCH_REQUEST_INVALID", "error.branches.request_invalid");
        }
        validateText(nameEn, nameAr, regionEn, regionAr);
    }

    private void validateText(String nameEn, String nameAr, String regionEn, String regionAr) {
        if (nameEn == null || nameEn.isBlank() || nameAr == null || nameAr.isBlank()
                || (regionEn != null && regionEn.isBlank()) || (regionAr != null && regionAr.isBlank())) {
            throw badRequest("BANK_BRANCH_REQUEST_INVALID", "error.branches.request_invalid");
        }
    }

    private String normalize(String value) { return value == null ? null : value.trim(); }

    private BankBranchException notFound() {
        return new BankBranchException(HttpStatus.NOT_FOUND, "BANK_BRANCH_NOT_FOUND", "error.branches.not_found");
    }

    private BankBranchException badRequest(String code, String key) {
        return new BankBranchException(HttpStatus.BAD_REQUEST, code, key);
    }

    private BankBranchException conflict(String code, String key) {
        return new BankBranchException(HttpStatus.CONFLICT, code, key);
    }
}
