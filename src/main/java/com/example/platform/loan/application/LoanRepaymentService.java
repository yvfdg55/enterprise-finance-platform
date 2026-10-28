package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanApplicationStatus;
import com.example.platform.loan.domain.LoanCreditAssessmentRecord;
import com.example.platform.loan.domain.LoanRepaymentException;
import com.example.platform.loan.domain.LoanRepaymentInstallment;
import com.example.platform.loan.domain.LoanRepaymentSchedule;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.loan.persistence.LoanCreditAssessmentRepository;
import com.example.platform.loan.persistence.LoanRepaymentScheduleRepository;
import com.example.platform.workflow.application.WorkflowService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoanRepaymentService {
    private static final int SCALE = 8;
    private final LoanApplicationRepository applications;
    private final LoanCreditAssessmentRepository assessments;
    private final LoanRepaymentScheduleRepository schedules;
    private final WorkflowService workflows;
    private final AuditEventService audit;

    public LoanRepaymentService(LoanApplicationRepository applications, LoanCreditAssessmentRepository assessments,
            LoanRepaymentScheduleRepository schedules, WorkflowService workflows, AuditEventService audit) {
        this.applications = applications;
        this.assessments = assessments;
        this.schedules = schedules;
        this.workflows = workflows;
        this.audit = audit;
    }

    @Transactional
    public LoanRepaymentSchedule approveAndSchedule(UUID applicationId, ApproveLoanApplicationCommand command) {
        IdentityPrincipal actor = requireActor("loans:approve");
        validate(command);
        LoanApplicationRecord application = applications.findById(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND", "error.loan.not_found"));
        if (application.status() == LoanApplicationStatus.SUBMITTED) {
            applications.markUnderReview(applicationId);
            application = applications.findById(applicationId).orElseThrow();
        }
        if (application.status() != LoanApplicationStatus.UNDER_REVIEW) {
            throw error(HttpStatus.CONFLICT, "LOAN_APPROVAL_STATE_INVALID", "error.loan.approval_state_invalid");
        }
        if (!workflows.isApprovedForResource(application.workflowRequestId(), "LOAN_APPLICATION", "LOAN_APPLICATION", applicationId)) {
            throw error(HttpStatus.CONFLICT, "LOAN_WORKFLOW_NOT_APPROVED", "error.loan.workflow_not_approved");
        }
        LoanCreditAssessmentRecord assessment = assessments.findByApplicationId(applicationId).orElseThrow(() ->
                error(HttpStatus.CONFLICT, "LOAN_ASSESSMENT_REQUIRED", "error.loan.assessment_required"));
        if (!"PASS".equals(assessment.outcome()) || assessment.maximumApprovedAmount().compareTo(application.requestedAmount()) < 0) {
            throw error(HttpStatus.CONFLICT, "LOAN_CREDIT_NOT_APPROVED", "error.loan.credit_not_approved");
        }
        if (applications.approve(applicationId) != 1) {
            throw error(HttpStatus.CONFLICT, "LOAN_APPROVAL_CONFLICT", "error.loan.approval_conflict");
        }
        LoanRepaymentSchedule schedule = buildSchedule(application, command, actor.getUserId());
        if (schedules.insertSchedule(schedule) != 1) {
            throw error(HttpStatus.CONFLICT, "LOAN_SCHEDULE_CONFLICT", "error.loan.schedule_conflict");
        }
        for (LoanRepaymentInstallment line : schedule.installments()) {
            schedules.insertInstallment(schedule.scheduleId(), line);
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.APPROVED", "LOANS", applicationId,
                "LOAN_APPLICATION", application.customerProfileId(), null, "UNDER_REVIEW", "APPROVED",
                AuditOutcome.SUCCESS, "LOAN_APPROVED", "LOAN_APPROVED"));
        return schedules.findByApplicationId(applicationId).orElseThrow();
    }

    @Transactional(readOnly = true)
    public LoanRepaymentSchedule getSchedule(UUID applicationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IdentityPrincipal actor = requireActor(authentication, "loans:schedule:read:own", "loans:schedule:read:any");
        LoanApplicationRecord application = applications.findById(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_APPLICATION_NOT_FOUND", "error.loan.not_found"));
        if (!has(authentication, "loans:schedule:read:any") && !application.createdByUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The repayment schedule is not visible to this identity");
        }
        return schedules.findByApplicationId(applicationId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "LOAN_SCHEDULE_NOT_FOUND", "error.loan.schedule_not_found"));
    }

    private LoanRepaymentSchedule buildSchedule(LoanApplicationRecord application, ApproveLoanApplicationCommand command, UUID actor) {
        BigDecimal principal = application.requestedAmount().setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal monthlyRate = BigDecimal.valueOf(command.annualInterestRateBps())
                .divide(BigDecimal.valueOf(10000L * 12L), 12, RoundingMode.HALF_UP);
        BigDecimal principalPart = principal.divide(BigDecimal.valueOf(command.installmentCount()), SCALE, RoundingMode.DOWN);
        BigDecimal balance = principal;
        BigDecimal totalInterest = BigDecimal.ZERO.setScale(SCALE);
        List<LoanRepaymentInstallment> lines = new ArrayList<>();
        for (int number = 1; number <= command.installmentCount(); number++) {
            BigDecimal principalDue = number == command.installmentCount() ? balance : principalPart;
            BigDecimal interestDue = balance.multiply(monthlyRate).setScale(SCALE, RoundingMode.HALF_UP);
            BigDecimal totalDue = principalDue.add(interestDue).setScale(SCALE, RoundingMode.HALF_UP);
            lines.add(new LoanRepaymentInstallment(UUID.randomUUID(), number, command.firstDueDate().plusMonths(number - 1L),
                    principalDue, interestDue, totalDue, "DUE"));
            balance = balance.subtract(principalDue).setScale(SCALE, RoundingMode.HALF_UP);
            totalInterest = totalInterest.add(interestDue).setScale(SCALE, RoundingMode.HALF_UP);
        }
        return new LoanRepaymentSchedule(UUID.randomUUID(), application.applicationId(), application.currencyCode(), principal,
                command.annualInterestRateBps(), command.installmentCount(), command.firstDueDate(), totalInterest,
                principal.add(totalInterest).setScale(SCALE, RoundingMode.HALF_UP), actor, Instant.now(), lines);
    }

    private void validate(ApproveLoanApplicationCommand c) {
        if (c == null || c.annualInterestRateBps() < 0 || c.annualInterestRateBps() > 5000
                || c.installmentCount() < 1 || c.installmentCount() > 600 || c.firstDueDate() == null
                || c.firstDueDate().isBefore(LocalDate.now().plusDays(1))) {
            throw error(HttpStatus.BAD_REQUEST, "LOAN_SCHEDULE_INVALID", "error.loan.schedule_invalid");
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

    private LoanRepaymentException error(HttpStatus status, String code, String key) {
        return new LoanRepaymentException(status, code, key);
    }
}
