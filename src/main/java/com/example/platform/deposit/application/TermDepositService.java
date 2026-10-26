package com.example.platform.deposit.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.deposit.domain.TermDepositException;
import com.example.platform.deposit.domain.TermDepositRecord;
import com.example.platform.deposit.domain.TermDepositStatus;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.interest.domain.InterestRateVersionRecord;
import com.example.platform.interest.persistence.InterestRateRepository;
import com.example.platform.deposit.persistence.TermDepositRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TermDepositService {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private final TermDepositRepository deposits;
    private final InterestRateRepository rates;
    private final CustomerAccountRepository accounts;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;

    public TermDepositService(TermDepositRepository deposits, InterestRateRepository rates,
            CustomerAccountRepository accounts, PrivacyAuthorizationPolicy privacy, AuditEventService audit) {
        this.deposits = deposits;
        this.rates = rates;
        this.accounts = accounts;
        this.privacy = privacy;
        this.audit = audit;
    }

    @Transactional
    public TermDepositRecord open(OpenTermDepositCommand command) {
        IdentityPrincipal actor = requireActor("deposits:create:own", "deposits:create:any");
        requirePrivacy();
        if (command == null || command.customerAccountId() == null || command.rateVersionId() == null
                || command.principalAmount() == null || command.principalAmount().signum() <= 0
                || command.termDays() < 1 || command.termDays() > 3650 || command.idempotencyKey() == null
                || !KEY.matcher(command.idempotencyKey()).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "TERM_DEPOSIT_REQUEST_INVALID", "error.deposit.request_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(command.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_ACCOUNT_NOT_FOUND", "error.deposit.account_not_found"));
        requireOwnerOrAny(actor, account, "deposits:create:any");
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_ACCOUNT_INACTIVE", "error.deposit.account_inactive");
        }
        InterestRateVersionRecord rate = rates.findById(command.rateVersionId()).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_RATE_NOT_FOUND", "error.deposit.rate_not_found"));
        LocalDate start = LocalDate.now(ZoneOffset.UTC);
        LocalDate maturity = start.plusDays(command.termDays());
        if (!account.productId().equals(rate.productId()) || !account.baseCurrency().equals(rate.currencyCode())
                || !"FIXED".equals(rate.rateType()) || rate.annualRate() == null
                || start.isBefore(rate.effectiveFrom())
                || (rate.effectiveTo() != null && !maturity.isBefore(rate.effectiveTo()))) {
            throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_RATE_INVALID", "error.deposit.rate_invalid");
        }
        String keyHash = sha256(command.idempotencyKey());
        String requestHash = sha256(command.customerAccountId() + "|" + command.rateVersionId() + "|"
                + command.principalAmount().stripTrailingZeros() + "|" + command.termDays());
        var existing = deposits.findByIdempotencyHash(keyHash);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(requestHash)) {
                throw error(HttpStatus.CONFLICT, "TERM_DEPOSIT_IDEMPOTENCY_CONFLICT", "error.deposit.idempotency_conflict");
            }
            return existing.get();
        }
        InstantPair timestamps = InstantPair.now();
        TermDepositRecord deposit = new TermDepositRecord(UUID.randomUUID(), account.accountId(), account.ownerIdentityUserId(),
                rate.rateVersionId(), command.principalAmount(), rate.annualRate(), rate.dayCountBasis(), account.baseCurrency(),
                command.termDays(), start, maturity, TermDepositStatus.DRAFT, keyHash, requestHash, actor.getUserId(),
                timestamps.created(), timestamps.updated());
        if (deposits.insert(deposit) != 1) {
            return deposits.findByIdempotencyHash(keyHash).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "TERM_DEPOSIT_IDEMPOTENCY_CONFLICT", "error.deposit.idempotency_conflict"));
        }
        audit.record(AuditEventDraft.user(actor.getUserId(), "TERM_DEPOSIT.DRAFT_CREATED", "TERM_DEPOSIT",
                deposit.depositId(), "TERM_DEPOSIT", deposit.customerAccountId(), rate.rateVersionId(), null,
                "DRAFT", AuditOutcome.SUCCESS, "TERM_DEPOSIT_DRAFT_CREATED",
                "TERM_DEPOSIT_DRAFT_CREATED"));
        return deposit;
    }

    @Transactional(readOnly = true)
    public TermDepositRecord get(UUID depositId) {
        IdentityPrincipal actor = requireActor("deposits:read:own", "deposits:read:any");
        requirePrivacy();
        TermDepositRecord deposit = deposits.findById(depositId).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "TERM_DEPOSIT_NOT_FOUND", "error.deposit.not_found"));
        if (!deposit.ownerIdentityUserId().equals(actor.getUserId()) && !has("deposits:read:any")) {
            throw new AccessDeniedException("The term deposit is not visible to this identity");
        }
        return deposit;
    }

    public BigDecimal projectedInterest(TermDepositRecord deposit) {
        BigDecimal divisor = switch (deposit.dayCountBasis()) {
            case "ACTUAL_366" -> BigDecimal.valueOf(366);
            case "THIRTY_360" -> BigDecimal.valueOf(360);
            default -> BigDecimal.valueOf(365);
        };
        return deposit.principalAmount().multiply(deposit.annualRate())
                .multiply(BigDecimal.valueOf(deposit.termDays())).divide(divisor, 8, RoundingMode.HALF_UP);
    }

    private void requirePrivacy() {
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), "TERM_DEPOSIT")) {
            throw new AccessDeniedException("Term-deposit privacy permission is required");
        }
    }

    private IdentityPrincipal requireActor(String... authorities) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal actor)
                || java.util.Arrays.stream(authorities).noneMatch(this::has)) {
            throw new AccessDeniedException("The required term-deposit authority is missing");
        }
        return actor;
    }

    private void requireOwnerOrAny(IdentityPrincipal actor, CustomerAccountRecord account, String anyAuthority) {
        if (!account.ownerIdentityUserId().equals(actor.getUserId()) && !has(anyAuthority)) {
            throw new AccessDeniedException("The term deposit is not owned by this identity");
        }
    }

    private boolean has(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required", exception);
        }
    }

    private TermDepositException error(HttpStatus status, String code, String key) {
        return new TermDepositException(status, code, key);
    }

    private record InstantPair(java.time.Instant created, java.time.Instant updated) {
        static InstantPair now() { java.time.Instant now = java.time.Instant.now(); return new InstantPair(now, now); }
    }
}
