package com.example.platform.interest.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.persistence.AccountProductRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.interest.domain.InterestAccrualRecord;
import com.example.platform.interest.domain.InterestRateTierRecord;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InterestRateService {
    private static final ZoneId BANK_ZONE = ZoneId.of("Africa/Cairo");
    private static final int SCALE = 8;
    private final InterestRateRepository rates;
    private final AccountProductRepository products;
    private final CustomerAccountRepository accounts;
    private final LedgerAccountPostingQueryService ledger;
    private final AuditEventService auditEvents;

    public InterestRateService(InterestRateRepository rates, AccountProductRepository products,
            CustomerAccountRepository accounts, LedgerAccountPostingQueryService ledger, AuditEventService auditEvents) {
        this.rates = rates;
        this.products = products;
        this.accounts = accounts;
        this.ledger = ledger;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public InterestRateVersionRecord createVersion(UUID productId, String currencyCode, String rateType,
            BigDecimal annualRate, String dayCountBasis, String accrualFrequency, LocalDate effectiveFrom,
            LocalDate effectiveTo, List<InterestRateTierRecord> tiers) {
        UUID actorId = requireActor("accounts:products:interest:update");
        if (effectiveFrom == null || (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom))) {
            throw badRequest("INTEREST_RATE_PERIOD_INVALID", "error.interest.rate_period_invalid");
        }
        var product = products.find(productId, true).orElseThrow(() -> conflict("ACCOUNT_PRODUCT_NOT_FOUND", "error.accounts.product_not_found"));
        if (product.status() != AccountProductStatus.DRAFT || !product.supportedCurrencies().contains(currencyCode)) {
            throw conflict("INTEREST_RATE_PRODUCT_INVALID", "error.interest.product_invalid");
        }
        List<InterestRateTierRecord> safeTiers = tiers == null ? List.of() : tiers;
        if ("FIXED".equals(rateType) && (annualRate == null || !safeTiers.isEmpty())) {
            throw badRequest("INTEREST_RATE_DEFINITION_INVALID", "error.interest.rate_definition_invalid");
        }
        if ("TIERED".equals(rateType) && (annualRate != null || safeTiers.isEmpty())) {
            throw badRequest("INTEREST_RATE_DEFINITION_INVALID", "error.interest.rate_definition_invalid");
        }
        validateTiers(safeTiers);
        try {
            InterestRateVersionRecord result = rates.insertVersion(productId, currencyCode, rateType, annualRate,
                    dayCountBasis, accrualFrequency, effectiveFrom, effectiveTo, actorId, safeTiers);
            auditEvents.record(AuditEventDraft.user(actorId, "ACCOUNT_PRODUCT.INTEREST_RATE_VERSION_CREATED", "ACCOUNTS",
                    result.rateVersionId(), "INTEREST_RATE_VERSION", productId, productId, null, result.versionNo() + "",
                    AuditOutcome.SUCCESS, "INTEREST_RATE_VERSION_CREATED", "INTEREST_RATE_VERSION_CREATED"));
            return result;
        } catch (DataIntegrityViolationException exception) {
            throw conflict("INTEREST_RATE_CONFLICT", "error.interest.rate_conflict");
        }
    }

    @Transactional
    public InterestAccrualRecord calculate(UUID accountId, LocalDate periodStart, LocalDate periodEnd) {
        UUID actorId = requireActor("accounts:interest:accrue");
        if (periodStart == null || periodEnd == null || !periodEnd.isAfter(periodStart)) {
            throw badRequest("INTEREST_ACCRUAL_PERIOD_INVALID", "error.interest.accrual_period_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(accountId, true).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
        var snapshot = rates.findSnapshot(accountId, account.baseCurrency()).orElseThrow(() ->
                conflict("INTEREST_RATE_SNAPSHOT_MISSING", "error.interest.snapshot_missing"));
        InterestRateVersionRecord version = rates.findById(snapshot.rateVersionId()).orElseThrow(() ->
                conflict("INTEREST_RATE_VERSION_MISSING", "error.interest.version_missing"));
        long days = ChronoUnit.DAYS.between(periodStart, periodEnd);
        BigDecimal divisor = divisor(version.dayCountBasis(), periodStart);
        BigDecimal totalBase = BigDecimal.ZERO;
        BigDecimal totalInterest = BigDecimal.ZERO;
        for (LocalDate date = periodStart; date.isBefore(periodEnd); date = date.plusDays(1)) {
            Instant day = date.atStartOfDay(BANK_ZONE).toInstant();
            BigDecimal balance = ledger.customerAccountSubledgerBalanceAt(accountId, account.baseCurrency(), day);
            BigDecimal base = balance.max(BigDecimal.ZERO);
            BigDecimal rate = applicableRate(version, base);
            totalBase = totalBase.add(base);
            totalInterest = totalInterest.add(base.multiply(rate).divide(divisor, 18, RoundingMode.HALF_UP));
        }
        BigDecimal averageBase = days == 0 ? BigDecimal.ZERO : totalBase.divide(BigDecimal.valueOf(days), SCALE, RoundingMode.HALF_UP);
        InterestAccrualRecord accrual = new InterestAccrualRecord(UUID.randomUUID(), accountId, snapshot.snapshotId(),
                account.baseCurrency(), periodStart, periodEnd, averageBase, applicableRate(version, averageBase),
                version.dayCountBasis(), BigDecimal.valueOf(days), totalInterest.setScale(SCALE, RoundingMode.HALF_UP),
                "CALCULATED", Instant.now(), actorId);
        InterestAccrualRecord stored = rates.insertAccrual(accrual).orElseThrow(() ->
                conflict("INTEREST_ACCRUAL_ALREADY_EXISTS", "error.interest.accrual_already_exists"));
        auditEvents.record(AuditEventDraft.user(actorId, "INTEREST.ACCRUAL_CALCULATED", "INTEREST",
                stored.accrualId(), "ACCOUNT_INTEREST_ACCRUAL", accountId, stored.snapshotId(), null,
                stored.interestAmount().toPlainString(), AuditOutcome.SUCCESS, "INTEREST_ACCRUAL_CALCULATED",
                "INTEREST_ACCRUAL_CALCULATED"));
        return stored;
    }

    private BigDecimal applicableRate(InterestRateVersionRecord version, BigDecimal balance) {
        if ("FIXED".equals(version.rateType())) return version.annualRate();
        return version.tiers().stream().filter(t -> balance.compareTo(t.lowerBalance()) >= 0
                && (t.upperBalance() == null || balance.compareTo(t.upperBalance()) < 0))
                .max(Comparator.comparingInt(InterestRateTierRecord::tierOrder))
                .map(InterestRateTierRecord::annualRate).orElse(BigDecimal.ZERO);
    }

    private BigDecimal divisor(String basis, LocalDate start) {
        return switch (basis) {
            case "ACTUAL_366" -> BigDecimal.valueOf(366);
            case "THIRTY_360" -> BigDecimal.valueOf(360);
            default -> BigDecimal.valueOf(365);
        };
    }

    private void validateTiers(List<InterestRateTierRecord> tiers) {
        List<InterestRateTierRecord> ordered = tiers.stream().sorted(Comparator.comparingInt(InterestRateTierRecord::tierOrder)).toList();
        BigDecimal expectedLower = BigDecimal.ZERO;
        for (int index = 0; index < ordered.size(); index++) {
            InterestRateTierRecord tier = ordered.get(index);
            if (tier.lowerBalance() == null || tier.annualRate() == null || tier.lowerBalance().compareTo(expectedLower) != 0
                    || (tier.upperBalance() != null && tier.upperBalance().compareTo(tier.lowerBalance()) <= 0)
                    || (tier.upperBalance() == null && index != ordered.size() - 1)) {
                throw badRequest("INTEREST_RATE_TIERS_INVALID", "error.interest.tiers_invalid");
            }
            expectedLower = tier.upperBalance() == null ? expectedLower : tier.upperBalance();
        }
        if (!ordered.isEmpty() && ordered.get(ordered.size() - 1).upperBalance() != null) {
            throw badRequest("INTEREST_RATE_TIERS_INVALID", "error.interest.tiers_invalid");
        }
    }

    private UUID requireActor(String authority) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof IdentityPrincipal principal)
                || auth.getAuthorities().stream().noneMatch(a -> authority.equals(a.getAuthority()))) {
            throw new org.springframework.security.access.AccessDeniedException("Forbidden");
        }
        return principal.getUserId();
    }
    private CustomerAccountException badRequest(String c, String k) { return new CustomerAccountException(HttpStatus.BAD_REQUEST, c, k); }
    private CustomerAccountException conflict(String c, String k) { return new CustomerAccountException(HttpStatus.CONFLICT, c, k); }
    private CustomerAccountException notFound(String c, String k) { return new CustomerAccountException(HttpStatus.NOT_FOUND, c, k); }
}
