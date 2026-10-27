package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanApplicationStatus;
import com.example.platform.loan.domain.LoanCreditAssessmentException;
import com.example.platform.loan.domain.LoanCreditAssessmentRecord;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.loan.persistence.LoanCreditAssessmentRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoanCreditAssessmentService {
    private final LoanApplicationRepository applications;
    private final LoanCreditAssessmentRepository assessments;
    private final AuditEventService audit;

    public LoanCreditAssessmentService(LoanApplicationRepository applications,
            LoanCreditAssessmentRepository assessments, AuditEventService audit) {
        this.applications = applications;
        this.assessments = assessments;
        this.audit = audit;
    }

    @Transactional
    public LoanCreditAssessmentRecord assess(UUID applicationId, LoanCreditAssessmentCommand command) {
        IdentityPrincipal actor = requireActor("loans:assess");
        validate(command);
        LoanApplicationRecord application = applications.findById(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND", "error.loan.not_found"));
        if (application.status() != LoanApplicationStatus.SUBMITTED
                && application.status() != LoanApplicationStatus.UNDER_REVIEW) {
            throw error(HttpStatus.CONFLICT, "LOAN_ASSESSMENT_STATE_INVALID", "error.loan.assessment_state_invalid");
        }
        var existing = assessments.findByApplicationId(applicationId);
        if (existing.isPresent()) {
            return existing.get();
        }
        BigDecimal dti = command.monthlyObligations().divide(command.monthlyIncome(), 8, RoundingMode.HALF_UP);
        BigDecimal requestedToIncome = application.requestedAmount().divide(command.monthlyIncome(), 8, RoundingMode.HALF_UP);
        int score;
        String risk;
        String outcome;
        String tier;
        BigDecimal limit;
        String rationale;
        if (dti.compareTo(new BigDecimal("0.60")) > 0 || requestedToIncome.compareTo(new BigDecimal("24")) > 0) {
            score = 20;
            risk = "DECLINE";
            outcome = "DECLINE";
            tier = "NONE";
            limit = BigDecimal.ZERO;
            rationale = dti.compareTo(new BigDecimal("0.60")) > 0 ? "DTI_TOO_HIGH" : "AMOUNT_TO_INCOME_TOO_HIGH";
        } else if (dti.compareTo(new BigDecimal("0.40")) > 0 || requestedToIncome.compareTo(new BigDecimal("12")) > 0) {
            score = 55;
            risk = "HIGH";
            outcome = "REFER";
            tier = "CREDIT_COMMITTEE";
            limit = application.requestedAmount();
            rationale = "MANUAL_CREDIT_REVIEW_REQUIRED";
        } else if (dti.compareTo(new BigDecimal("0.25")) > 0 || requestedToIncome.compareTo(new BigDecimal("6")) > 0) {
            score = 75;
            risk = "MEDIUM";
            outcome = "PASS";
            tier = "SENIOR";
            limit = application.requestedAmount();
            rationale = "STANDARD_LIMIT_WITH_SENIOR_APPROVAL";
        } else {
            score = 90;
            risk = "LOW";
            outcome = "PASS";
            tier = "STANDARD";
            limit = application.requestedAmount();
            rationale = "WITHIN_STANDARD_LIMIT";
        }
        LoanCreditAssessmentRecord assessment = new LoanCreditAssessmentRecord(UUID.randomUUID(), applicationId,
                command.monthlyIncome(), command.monthlyObligations(), application.requestedAmount(), dti, score,
                risk, outcome, tier, limit, actor.getUserId(), Instant.now(), rationale);
        assessments.insert(assessment);
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.CREDIT_ASSESSED", "LOANS", applicationId,
                "LOAN_APPLICATION", application.customerProfileId(), null, null, outcome, AuditOutcome.SUCCESS,
                rationale, "LOAN_CREDIT_ASSESSED"));
        return assessment;
    }

    @Transactional(readOnly = true)
    public LoanCreditAssessmentRecord get(UUID applicationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = requireActor(authentication, "loans:read:own", "loans:read:any");
        LoanCreditAssessmentRecord assessment = assessments.findByApplicationId(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_ASSESSMENT_NOT_FOUND", "error.loan.assessment_not_found"));
        LoanApplicationRecord application = applications.findById(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND", "error.loan.not_found"));
        if (!has(authentication, "loans:read:any") && !application.createdByUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The loan assessment is not visible to this identity");
        }
        return assessment;
    }

    private void validate(LoanCreditAssessmentCommand c) {
        if (c == null || c.monthlyIncome() == null || c.monthlyIncome().signum() <= 0
                || c.monthlyObligations() == null || c.monthlyObligations().signum() < 0
                ) {
            throw error(HttpStatus.BAD_REQUEST, "LOAN_ASSESSMENT_INVALID", "error.loan.assessment_invalid");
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

    private LoanCreditAssessmentException error(HttpStatus status, String code, String key) {
        return new LoanCreditAssessmentException(status, code, key);
    }
}
