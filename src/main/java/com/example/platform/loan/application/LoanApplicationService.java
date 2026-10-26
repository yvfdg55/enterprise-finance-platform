package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.api.WorkflowRequestResponse;
import com.example.platform.workflow.application.WorkflowService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoanApplicationService {
    private final LoanApplicationRepository applications;
    private final WorkflowService workflows;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;

    public LoanApplicationService(LoanApplicationRepository applications, WorkflowService workflows,
            PrivacyAuthorizationPolicy privacy, AuditEventService audit) {
        this.applications = applications;
        this.workflows = workflows;
        this.privacy = privacy;
        this.audit = audit;
    }

    @Transactional
    public LoanApplicationRecord apply(BigDecimal amount, String currency, int termMonths, String idempotencyKey) {
        IdentityPrincipal actor = actor();
        requireAuthority("loans:apply:own");
        requireAuthority("loans:read:own");
        requirePrivacy();
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2 || amount.precision() > 19
                || currency == null || !currency.matches("[A-Z]{3}")
                || termMonths < 1 || termMonths > 360
                || idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9._:-]{8,128}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "LOAN_APPLICATION_INVALID");
        }
        String keyHash = sha256(idempotencyKey);
        String requestHash = sha256(amount.stripTrailingZeros().toPlainString() + "|" + currency + "|" + termMonths);
        applications.lockIdempotencyKey(keyHash);
        var existing = applications.findByIdempotencyHash(keyHash);
        if (existing.isPresent()) {
            LoanApplicationRecord record = existing.get();
            if (!record.ownerIdentityUserId().equals(actor.getUserId()) || !record.requestHash().equals(requestHash)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "LOAN_APPLICATION_IDEMPOTENCY_CONFLICT");
            }
            return record;
        }

        UUID applicationId = UUID.randomUUID();
        WorkflowRequestResponse workflow = workflows.create(new CreateWorkflowRequest(
                "LOAN_APPLICATION_REVIEW", applicationId, actor.getUserId(), "LOAN_APPLICATION_SUBMITTED", null));
        Instant now = Instant.now();
        LoanApplicationRecord record = new LoanApplicationRecord(applicationId, actor.getUserId(),
                amount.setScale(2), currency, termMonths, workflow.requestId(), keyHash, requestHash,
                actor.getUserId(), now);
        if (applications.insert(record) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "LOAN_APPLICATION_CREATE_CONFLICT");
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.APPLICATION_SUBMITTED", "LOANS",
                workflow.requestId(), "LOAN_APPLICATION", applicationId, null, null, "PENDING",
                AuditOutcome.SUCCESS, "LOAN_APPLICATION_SUBMITTED", "LOAN_APPLICATION_RECORDED"));
        return record;
    }

    @Transactional(readOnly = true)
    public LoanApplicationView get(UUID applicationId) {
        requirePrivacy();
        LoanApplicationRecord record = applications.findById(applicationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND"));
        IdentityPrincipal actor = actor();
        boolean owner = record.ownerIdentityUserId().equals(actor.getUserId());
        if ((!owner && !hasAuthority("loans:read:any"))
                || (owner && !hasAuthority("loans:read:own") && !hasAuthority("loans:read:any"))) {
            throw new AccessDeniedException("The loan application is not visible to this identity");
        }
        return new LoanApplicationView(record, workflows.get(record.workflowRequestId()));
    }

    public record LoanApplicationView(LoanApplicationRecord application, WorkflowRequestResponse workflow) { }

    private void requirePrivacy() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !privacy.mayAccess(authentication, "LOAN_APPLICATION")) {
            throw new AccessDeniedException("The loan application data classification does not allow this access");
        }
    }

    private IdentityPrincipal actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required");
        }
        return principal;
    }

    private boolean hasAuthority(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private void requireAuthority(String authority) {
        if (!hasAuthority(authority)) {
            throw new AccessDeniedException("The required loan authority is missing");
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
