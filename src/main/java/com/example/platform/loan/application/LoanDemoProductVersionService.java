package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import com.example.platform.ledger.persistence.LedgerCurrencyPolicyRepository;
import com.example.platform.loan.api.CreateLoanDemoProductVersionRequest;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LoanDemoProductVersionService {
    private static final String PRIVACY_CATEGORY = "LOAN_APPLICATION";
    private static final String DEMO_CONFIGURATION = "NON_PRODUCTION_DEMO_ASSUMPTION";

    private final JdbcTemplate jdbc;
    private final LedgerCurrencyPolicyRepository currencyPolicies;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;

    public LoanDemoProductVersionService(JdbcTemplate jdbc, LedgerCurrencyPolicyRepository currencyPolicies,
            PrivacyAuthorizationPolicy privacy, AuditEventService audit) {
        this.jdbc = jdbc;
        this.currencyPolicies = currencyPolicies;
        this.privacy = privacy;
        this.audit = audit;
    }

    @Transactional
    public LoanDemoProductVersionResponse create(CreateLoanDemoProductVersionRequest request) {
        IdentityPrincipal actor = currentActor();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication.getAuthorities().stream()
                .noneMatch(authority -> "loans:products:manage".equals(authority.getAuthority()))) {
            throw new AccessDeniedException("The required loan product management authority is missing");
        }
        if (!privacy.mayAccess(authentication, PRIVACY_CATEGORY)) {
            throw new AccessDeniedException("The loan product data classification does not allow this access");
        }
        validate(request);

        LedgerCurrencyPolicy currencyPolicy = currencyPolicies.find(request.currencyCode())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "LOAN_DEMO_PRODUCT_CURRENCY_NOT_CONFIGURED"));
        if (currencyPolicy.fractionDigits() < 0 || currencyPolicy.fractionDigits() > 2
                || request.minimumPrincipal().scale() > currencyPolicy.fractionDigits()
                || request.maximumPrincipal().scale() > currencyPolicy.fractionDigits()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "LOAN_DEMO_PRODUCT_PRINCIPAL_SCALE_INVALID_FOR_CURRENCY");
        }

        // Transaction-scoped lock serializes version allocation per product code.
        jdbc.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(?, 0))) lock_result", Integer.class,
                "loan_demo_products:" + request.productCode());
        Integer currentMax = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_no), 0) FROM loan_demo_products WHERE product_code = ?",
                Integer.class, request.productCode());
        int version = Math.addExact(currentMax == null ? 0 : currentMax, 1);
        jdbc.update("""
                INSERT INTO loan_demo_products(product_code, version_no, currency_code, minimum_principal,
                    maximum_principal, minimum_term_months, maximum_term_months, annual_rate,
                    origination_fee_rate, active, demo_only, configuration_reference, created_by_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE, TRUE, ?, ?)
                """, request.productCode(), version, request.currencyCode(),
                request.minimumPrincipal().setScale(2), request.maximumPrincipal().setScale(2),
                request.minimumTermMonths(), request.maximumTermMonths(), request.annualRate(),
                request.originationFeeRate(), DEMO_CONFIGURATION, actor.getUserId());

        UUID operationId = UUID.randomUUID();
        audit.record(AuditEventDraft.user(actor.getUserId(), "LOAN.DEMO_PRODUCT_VERSION_CREATED", "LOANS",
                operationId, "LOAN_DEMO_PRODUCT", null, null, null, "CREATED", AuditOutcome.SUCCESS,
                "DEMO_PRODUCT_VERSION_CREATED", "LOAN_DEMO_PRODUCT_VERSION_CREATED"));
        return new LoanDemoProductVersionResponse(request.productCode(), version, request.currencyCode(),
                request.minimumPrincipal().setScale(2), request.maximumPrincipal().setScale(2),
                request.minimumTermMonths(), request.maximumTermMonths(), request.annualRate(),
                request.originationFeeRate(), true, DEMO_CONFIGURATION);
    }

    private void validate(CreateLoanDemoProductVersionRequest request) {
        if (request == null || request.minimumPrincipal() == null || request.maximumPrincipal() == null
                || request.annualRate() == null || request.originationFeeRate() == null
                || request.productCode() == null || !request.productCode().matches("[A-Z][A-Z0-9_-]{0,47}")
                || request.currencyCode() == null || !request.currencyCode().matches("[A-Z]{3}")
                || request.minimumPrincipal().signum() <= 0
                || request.maximumPrincipal().compareTo(request.minimumPrincipal()) < 0
                || request.minimumPrincipal().precision() > 19 || request.maximumPrincipal().precision() > 19
                || request.minimumPrincipal().scale() > 2 || request.maximumPrincipal().scale() > 2
                || request.minimumTermMonths() < 1 || request.minimumTermMonths() > 360
                || request.maximumTermMonths() < request.minimumTermMonths()
                || request.maximumTermMonths() > 360
                || request.annualRate().signum() < 0 || request.annualRate().compareTo(BigDecimal.ONE) > 0
                || request.originationFeeRate().signum() < 0
                || request.originationFeeRate().compareTo(BigDecimal.ONE) >= 0
                || request.annualRate().scale() > 8 || request.originationFeeRate().scale() > 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "LOAN_DEMO_PRODUCT_VERSION_INVALID");
        }
    }

    private IdentityPrincipal currentActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated identity is required");
        }
        return principal;
    }
}
