package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.loan.domain.LoanApplicationException;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanApplicationStatus;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.workflow.api.CreateWorkflowRequest;
import com.example.platform.workflow.application.WorkflowService;
import com.example.platform.workflow.api.WorkflowRequestResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoanApplicationService {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private final LoanApplicationRepository applications;
    private final JdbcTemplate jdbc;
    private final WorkflowService workflows;
    private final AuditEventService audit;

    public LoanApplicationService(LoanApplicationRepository applications, JdbcTemplate jdbc,
            WorkflowService workflows, AuditEventService audit) {
        this.applications = applications;
        this.jdbc = jdbc;
        this.workflows = workflows;
        this.audit = audit;
    }

    @Transactional
    public LoanApplicationRecord create(LoanApplicationCommand command) {
        IdentityPrincipal actor = requireActor("loans:apply");
        validate(command);
        requireKycAndOwnership(command.customerProfileId(), actor.getUserId());
        if (command.disbursementAccountId() != null) {
            requireAccountOwnership(command.disbursementAccountId(), command.customerProfileId());
        }
        String idempotencyHash = sha256(command.idempotencyKey());
        String requestHash = sha256(command.customerProfileId() + "|" + command.disbursementAccountId() + "|"
                + command.productCode() + "|" + command.currencyCode() + "|"
                + command.requestedAmount().stripTrailingZeros() + "|" + command.termMonths() + "|" + command.purposeCode());
        var existing = applications.findByIdempotencyHash(idempotencyHash);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(requestHash)) {
                throw error(HttpStatus.CONFLICT, "LOAN_IDEMPOTENCY_CONFLICT", "error.loan.idempotency_conflict");
            }
            return existing.get();
        }
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        LoanApplicationRecord draft = new LoanApplicationRecord(id, applicationNumber(id), command.customerProfileId(),
                command.disbursementAccountId(), command.productCode(), command.currencyCode(), command.requestedAmount(),
                command.termMonths(), command.purposeCode(), LoanApplicationStatus.DRAFT, null, idempotencyHash,
                requestHash, actor.getUserId(), now, now);
        if (applications.insert(draft) != 1) {
            return applications.findByIdempotencyHash(idempotencyHash).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "LOAN_IDEMPOTENCY_CONFLICT", "error.loan.idempotency_conflict"));
        }
        WorkflowRequestResponse workflow = workflows.create(new CreateWorkflowRequest(
                "LOAN_APPLICATION", id, null, "LOAN_APPLICATION_SUBMITTED", 43200));
        if (applications.submit(id, workflow.requestId()) != 1) {
            throw error(HttpStatus.CONFLICT, "LOAN_SUBMIT_CONFLICT", "error.loan.submit_conflict");
        }
        LoanApplicationRecord submitted = applications.findById(id).orElseThrow();
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.APPLICATION_CREATED", "LOANS", id,
                "LOAN_APPLICATION", command.customerProfileId(), null, null, submitted.status().name(),
                AuditOutcome.SUCCESS, "LOAN_APPLICATION_SUBMITTED", "LOAN_APPLICATION_SUBMITTED"));
        return submitted;
    }

    @Transactional(readOnly = true)
    public LoanApplicationRecord get(UUID id) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = requireActor(authentication, "loans:read:own", "loans:read:any");
        LoanApplicationRecord found = applications.findById(id).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND", "error.loan.not_found"));
        if (!has(authentication, "loans:read:any") && !found.createdByUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The loan application is not visible to this identity");
        }
        return found;
    }

    private void requireKycAndOwnership(UUID profileId, UUID actorId) {
        Integer eligible = jdbc.queryForObject("""
                SELECT COUNT(*) FROM customer_profiles p JOIN identity_users u ON u.id = p.identity_user_id
                WHERE p.id = ? AND p.status = 'ACTIVE' AND p.identity_user_id = ? AND u.status = 'ACTIVE'
                  AND EXISTS (SELECT 1 FROM kyc_cases k WHERE k.customer_profile_id = p.id AND k.status = 'APPROVED')
                """, Integer.class, profileId, actorId);
        if (eligible == null || eligible != 1) {
            throw error(HttpStatus.FORBIDDEN, "LOAN_KYC_REQUIRED", "error.loan.kyc_required");
        }
    }

    private void requireAccountOwnership(UUID accountId, UUID profileId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM customer_accounts WHERE account_id = ? AND customer_profile_id = ? AND status = 'ACTIVE'",
                Integer.class, accountId, profileId);
        if (count == null || count != 1) {
            throw error(HttpStatus.BAD_REQUEST, "LOAN_ACCOUNT_INVALID", "error.loan.account_invalid");
        }
    }

    private void validate(LoanApplicationCommand c) {
        if (c == null || c.customerProfileId() == null || c.productCode() == null || !CODE.matcher(c.productCode()).matches()
                || c.currencyCode() == null || !c.currencyCode().matches("[A-Z]{3}") || c.requestedAmount() == null
                || c.requestedAmount().signum() <= 0 || c.termMonths() < 1 || c.termMonths() > 600
                || c.purposeCode() == null || !CODE.matcher(c.purposeCode()).matches()
                || c.idempotencyKey() == null || !KEY.matcher(c.idempotencyKey()).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "LOAN_REQUEST_INVALID", "error.loan.request_invalid");
        }
    }

    private IdentityPrincipal requireActor(String authority) {
        return requireActor(SecurityContextHolder.getContext().getAuthentication(), authority);
    }

    private IdentityPrincipal requireActor(Authentication authentication, String... authorities) {
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal actor)
                || java.util.Arrays.stream(authorities).noneMatch(a -> has(authentication, a))) {
            throw new AccessDeniedException("The required loan authority is missing");
        }
        return actor;
    }

    private boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream().anyMatch(a -> authority.equals(a.getAuthority()));
    }

    private static String applicationNumber(UUID id) {
        long value = Math.floorMod(id.getMostSignificantBits(), 1_000_000_000_000L);
        return "LN" + String.format("%012d", value);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private LoanApplicationException error(HttpStatus status, String code, String key) {
        return new LoanApplicationException(status, code, key);
    }
}
