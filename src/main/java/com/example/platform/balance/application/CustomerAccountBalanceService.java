package com.example.platform.balance.application;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.application.CustomerAccountBalanceHoldQuery;
import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.accounts.product.domain.AccountProductChannelLimitRecord;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.balance.domain.CustomerAccountBalancePolicy;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation.ReservationStatus;
import com.example.platform.balance.domain.CustomerAccountBalanceSnapshot;
import com.example.platform.balance.persistence.CustomerAccountBalanceRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.ledger.application.LedgerAccountPostingSnapshot;
import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerAccountBalanceService implements CustomerAccountBalanceHoldQuery {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");
    private static final Pattern SOURCE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private static final ZoneId BANK_ZONE = ZoneId.of("Africa/Cairo");

    private final CustomerAccountBalanceRepository balances;
    private final CustomerAccountRepository accounts;
    private final LedgerAccountPostingQueryService ledger;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService auditEvents;

    public CustomerAccountBalanceService(CustomerAccountBalanceRepository balances,
            CustomerAccountRepository accounts, LedgerAccountPostingQueryService ledger,
            PrivacyAuthorizationPolicy privacy, AuditEventService auditEvents) {
        this.balances = balances;
        this.accounts = accounts;
        this.ledger = ledger;
        this.privacy = privacy;
        this.auditEvents = auditEvents;
    }

    /** Accounting balance is always recalculated from posted customer subledger movements and reconciled to GL. */
    @Transactional
    public CustomerAccountBalanceSnapshot readBalance(UUID accountId) {
        IdentityPrincipal actor = requireActor("accounts:balance:read:own", "accounts:balance:read:any");
        CustomerAccountRecord account = requireAccount(accountId, true);
        requireOwnershipOrAny(actor, account, "accounts:balance:read:own", "accounts:balance:read:any");
        Instant now = Instant.now();
        expireDue(account, now);
        return calculate(account, now);
    }

    @Transactional
    public java.util.List<CustomerAccountBalanceReservation> readReservations(UUID accountId) {
        IdentityPrincipal actor = requireActor("accounts:balance:read:own", "accounts:balance:read:any");
        CustomerAccountRecord account = requireAccount(accountId, true);
        requireOwnershipOrAny(actor, account, "accounts:balance:read:own", "accounts:balance:read:any");
        expireDue(account, Instant.now());
        return balances.findReservations(accountId);
    }

    @Transactional
    public CustomerAccountBalanceReservation createReservation(UUID accountId, BigDecimal requestedAmount,
            String currencyCode, String reasonCode, String sourceType, UUID sourceId,
            Instant expiresAt, String idempotencyKey) {
        IdentityPrincipal actor = requireActor("accounts:balance:reserve:own", "accounts:balance:reserve:any");
        validateReservationInput(requestedAmount, currencyCode, reasonCode, sourceType, sourceId, idempotencyKey);
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = digest("RESERVE|" + accountId + "|" + requestedAmount.stripTrailingZeros().toPlainString()
                + "|" + currencyCode + "|" + reasonCode + "|" + sourceType + "|" + sourceId + "|" + expiresAt);
        IdempotencyClaim claim = claimIdempotency(keyHash, "RESERVE", requestHash, null);
        if (!claim.created() && claim.record().reservationId() != null) {
            CustomerAccountBalanceReservation previous = balances.findReservation(claim.record().reservationId(), false)
                    .orElseThrow(() -> conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
            CustomerAccountRecord previousAccount = requireAccount(previous.accountId(), false);
            requireOwnershipOrAny(actor, previousAccount, "accounts:balance:reserve:own", "accounts:balance:reserve:any");
            if (!previous.accountId().equals(accountId)) {
                throw conflict("BALANCE_IDEMPOTENCY_CONFLICT", "error.balance.idempotency_conflict");
            }
            return previous;
        }

        CustomerAccountRecord account = requireAccount(accountId, true);
        requireOwnershipOrAny(actor, account, "accounts:balance:reserve:own", "accounts:balance:reserve:any");
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw conflict("BALANCE_ACCOUNT_NOT_ACTIVE", "error.balance.account_not_active");
        }
        if (!account.baseCurrency().equals(currencyCode)) {
            throw conflict("BALANCE_CURRENCY_MISMATCH", "error.balance.currency_mismatch");
        }
        int digits = balances.currencyFractionDigits(account.baseCurrency());
        BigDecimal amount = exactAmount(requestedAmount, digits);
        Instant now = Instant.now();
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw badRequest("BALANCE_EXPIRY_INVALID", "error.balance.expiry_invalid");
        }
        expireDue(account, now);
        CustomerAccountBalanceSnapshot current = calculate(account, now);
        if (current.availableBalance().compareTo(amount) < 0) {
            throw conflict("BALANCE_INSUFFICIENT_AVAILABLE", "error.balance.insufficient_available");
        }
        CustomerAccountBalanceReservation reservation = new CustomerAccountBalanceReservation(
                UUID.randomUUID(), accountId, amount, currencyCode, reasonCode, sourceType, sourceId,
                ReservationStatus.ACTIVE, actor.getUserId(), now, expiresAt, null, null, null, null);
        balances.insertReservation(reservation);
        if (balances.linkReservation(keyHash, reservation.reservationId()) != 1) {
            throw conflict("BALANCE_IDEMPOTENCY_CONFLICT", "error.balance.idempotency_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "BALANCE.RESERVATION_CREATED", "BALANCE",
                reservation.reservationId(), "ACCOUNT_RESERVATION", reservation.reservationId(), accountId,
                null, ReservationStatus.ACTIVE.name(), AuditOutcome.SUCCESS, reasonCode, "RESERVATION_CREATED"));
        return reservation;
    }

    @Transactional
    public CustomerAccountBalanceReservation releaseReservation(UUID reservationId, String reasonCode,
            String idempotencyKey) {
        IdentityPrincipal actor = requireActor("accounts:balance:reservation:release:own",
                "accounts:balance:reservation:release:any");
        validateTransitionInput(reservationId, reasonCode, idempotencyKey);
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = digest("RELEASE|" + reservationId + "|" + reasonCode);
        IdempotencyClaim claim = claimIdempotency(keyHash, "RELEASE", requestHash, reservationId);
        CustomerAccountBalanceReservation initial = balances.findReservation(reservationId, false)
                .orElseThrow(() -> conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
        CustomerAccountRecord account = requireAccount(initial.accountId(), claim.created());
        requireOwnershipOrAny(actor, account, "accounts:balance:reservation:release:own",
                "accounts:balance:reservation:release:any");
        if (!claim.created()) {
            return initial;
        }
        Instant now = Instant.now();
        expireDue(account, now);
        CustomerAccountBalanceReservation current = balances.findReservation(reservationId, true).orElseThrow(() ->
                conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
        if (current.status() == ReservationStatus.EXPIRED) {
            return current;
        }
        if (current.status() != ReservationStatus.ACTIVE) {
            throw conflict("BALANCE_RESERVATION_ALREADY_FINAL", "error.balance.reservation_already_final");
        }
        if (balances.releaseReservation(reservationId, now) != 1) {
            throw conflict("BALANCE_RESERVATION_ALREADY_FINAL", "error.balance.reservation_already_final");
        }
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "BALANCE.RESERVATION_RELEASED", "BALANCE",
                reservationId, "ACCOUNT_RESERVATION", reservationId, account.accountId(),
                ReservationStatus.ACTIVE.name(), ReservationStatus.RELEASED.name(), AuditOutcome.SUCCESS,
                reasonCode, "RESERVATION_RELEASED"));
        return reservation(reservationId);
    }

    /**
     * Captures only against an already-posted, exact customer-account GL debit. Future operation services must call
     * this inside the same outer transaction that posts that journal entry; an unlinked capture is rejected by SQL.
     */
    @Transactional
    public CustomerAccountBalanceReservation captureReservation(UUID reservationId, UUID postedLedgerEntryId,
            String reasonCode, String idempotencyKey) {
        IdentityPrincipal actor = requireActor("accounts:balance:reservation:capture:any", null);
        validateTransitionInput(reservationId, reasonCode, idempotencyKey);
        if (postedLedgerEntryId == null) {
            throw badRequest("BALANCE_CAPTURE_INVALID", "error.balance.capture_invalid");
        }
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = digest("CAPTURE|" + reservationId + "|" + postedLedgerEntryId + "|" + reasonCode);
        IdempotencyClaim claim = claimIdempotency(keyHash, "CAPTURE", requestHash, reservationId);
        if (!claim.created()) {
            return reservation(reservationId);
        }
        CustomerAccountBalanceReservation initial = balances.findReservation(reservationId, false)
                .orElseThrow(() -> conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
        CustomerAccountRecord account = requireAccount(initial.accountId(), true);
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw conflict("BALANCE_ACCOUNT_NOT_ACTIVE", "error.balance.account_not_active");
        }
        CustomerAccountBalanceReservation current = balances.findReservation(reservationId, true).orElseThrow(() ->
                conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
        Instant now = Instant.now();
        if (current.expiresAt() != null && !current.expiresAt().isAfter(now)) {
            expireDue(account, now);
            return reservation(reservationId);
        }
        if (current.status() != ReservationStatus.ACTIVE) {
            throw conflict("BALANCE_RESERVATION_ALREADY_FINAL", "error.balance.reservation_already_final");
        }
        validateCapturePosting(current, account, postedLedgerEntryId);
        if (balances.captureReservation(reservationId, postedLedgerEntryId, now) != 1) {
            throw conflict("BALANCE_RESERVATION_ALREADY_FINAL", "error.balance.reservation_already_final");
        }
        auditEvents.record(AuditEventDraft.user(actor.getUserId(), "BALANCE.RESERVATION_CAPTURED", "BALANCE",
                reservationId, "ACCOUNT_RESERVATION", reservationId, postedLedgerEntryId,
                ReservationStatus.ACTIVE.name(), ReservationStatus.CAPTURED.name(), AuditOutcome.SUCCESS,
                reasonCode, "RESERVATION_CAPTURED"));
        return reservation(reservationId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveReservations(UUID accountId) {
        return accountId != null && balances.hasActiveReservations(accountId, Instant.now());
    }

    @Transactional
    public int expireDueReservations(UUID accountId) {
        CustomerAccountRecord account = requireAccount(accountId, true);
        return expireDue(account, Instant.now());
    }

    /** Invoked after the accounts subledger listener and before a customer-account GL transaction commits. */
    @Transactional
    public void assertAvailableAfterPosting(UUID accountId) {
        CustomerAccountRecord account = requireAccount(accountId, true);
        Instant now = Instant.now();
        expireDue(account, now);
        CustomerAccountBalanceSnapshot snapshot = calculate(account, now);
        accounts.findProductSnapshot(accountId).ifPresent(product -> {
            if (product.maximumBalance() != null
                    && snapshot.accountingBalance().compareTo(product.maximumBalance()) > 0) {
                throw conflict("BALANCE_PRODUCT_MAXIMUM_EXCEEDED", "error.balance.product_maximum_exceeded");
            }
            if (product.minimumBalance() != null
                    && snapshot.accountingBalance().compareTo(product.minimumBalance()) < 0) {
                throw conflict("BALANCE_PRODUCT_MINIMUM_NOT_MET", "error.balance.product_minimum_not_met");
            }
            Instant dayStart = LocalDate.now(BANK_ZONE).atStartOfDay(BANK_ZONE).toInstant();
            Instant dayEnd = LocalDate.now(BANK_ZONE).plusDays(1).atStartOfDay(BANK_ZONE).toInstant();
            if (product.dailyCreditLimit() != null
                    && ledger.customerAccountDailyPostedAmount(accountId, account.baseCurrency(), LedgerLineSide.CREDIT,
                            dayStart, dayEnd).compareTo(product.dailyCreditLimit()) > 0) {
                throw conflict("BALANCE_DAILY_CREDIT_LIMIT_EXCEEDED", "error.balance.daily_credit_limit_exceeded");
            }
            if (product.dailyDebitLimit() != null
                    && ledger.customerAccountDailyPostedAmount(accountId, account.baseCurrency(), LedgerLineSide.DEBIT,
                            dayStart, dayEnd).compareTo(product.dailyDebitLimit()) > 0) {
                throw conflict("BALANCE_DAILY_DEBIT_LIMIT_EXCEEDED", "error.balance.daily_debit_limit_exceeded");
            }
            if (product.dailyTransactionCountLimit() != null
                    && ledger.customerAccountDailyPostedTransactionCount(accountId, account.baseCurrency(),
                            dayStart, dayEnd) > product.dailyTransactionCountLimit()) {
                throw conflict("BALANCE_DAILY_TRANSACTION_COUNT_LIMIT_EXCEEDED",
                        "error.balance.daily_transaction_count_limit_exceeded");
            }
            LocalDate bankDate = LocalDate.now(BANK_ZONE);
            Instant monthStart = bankDate.withDayOfMonth(1).atStartOfDay(BANK_ZONE).toInstant();
            Instant monthEnd = bankDate.withDayOfMonth(1).plusMonths(1).atStartOfDay(BANK_ZONE).toInstant();
            if (product.monthlyCreditLimit() != null
                    && ledger.customerAccountMonthlyEffectiveAmount(accountId, account.baseCurrency(), LedgerLineSide.CREDIT,
                            monthStart, monthEnd).compareTo(product.monthlyCreditLimit()) > 0) {
                throw conflict("BALANCE_MONTHLY_CREDIT_LIMIT_EXCEEDED", "error.balance.monthly_credit_limit_exceeded");
            }
            if (product.monthlyDebitLimit() != null
                    && ledger.customerAccountMonthlyEffectiveAmount(accountId, account.baseCurrency(), LedgerLineSide.DEBIT,
                            monthStart, monthEnd).compareTo(product.monthlyDebitLimit()) > 0) {
                throw conflict("BALANCE_MONTHLY_DEBIT_LIMIT_EXCEEDED", "error.balance.monthly_debit_limit_exceeded");
            }
            if (product.monthlyTransactionCountLimit() != null
                    && ledger.customerAccountMonthlyEffectiveTransactionCount(accountId, account.baseCurrency(),
                            monthStart, monthEnd) > product.monthlyTransactionCountLimit()) {
                throw conflict("BALANCE_MONTHLY_TRANSACTION_COUNT_LIMIT_EXCEEDED",
                        "error.balance.monthly_transaction_count_limit_exceeded");
            }
        });
        if (snapshot.availableBalance().signum() < 0) {
            throw conflict("BALANCE_POSTING_EXCEEDS_AVAILABLE", "error.balance.posting_exceeds_available");
        }
    }

    /** Applies all applicable channel/branch rules; the most specific rule cannot weaken the general rule. */
    @Transactional
    public void assertChannelBranchLimits(UUID accountId, String channelCode, UUID postedLedgerEntryId) {
        CustomerAccountRecord account = requireAccount(accountId, true);
        if (channelCode == null || postedLedgerEntryId == null) {
            return;
        }
        LedgerAccountPostingSnapshot line = ledger.findAccountLine(postedLedgerEntryId,
                account.ledgerControlAccountId()).orElseThrow(() ->
                conflict("BALANCE_LIMIT_CONTEXT_INVALID", "error.balance.limit_context_invalid"));
        String operationType = line.side().name();
        var rules = accounts.findProductChannelLimitSnapshots(accountId, channelCode,
                account.currentBranchId(), operationType);
        if (rules.isEmpty()) {
            return;
        }
        Instant dayStart = LocalDate.now(BANK_ZONE).atStartOfDay(BANK_ZONE).toInstant();
        Instant dayEnd = LocalDate.now(BANK_ZONE).plusDays(1).atStartOfDay(BANK_ZONE).toInstant();
        int count = ledger.customerAccountDailyPostedTransactionCount(accountId, account.baseCurrency(),
                dayStart, dayEnd);
        for (AccountProductChannelLimitRecord rule : rules) {
            if (rule.dailyCreditLimit() != null
                    && ledger.customerAccountDailyPostedAmount(accountId, account.baseCurrency(), LedgerLineSide.CREDIT,
                            dayStart, dayEnd).compareTo(rule.dailyCreditLimit()) > 0) {
                throw conflict("BALANCE_CHANNEL_CREDIT_LIMIT_EXCEEDED", "error.balance.channel_credit_limit_exceeded");
            }
            if (rule.dailyDebitLimit() != null
                    && ledger.customerAccountDailyPostedAmount(accountId, account.baseCurrency(), LedgerLineSide.DEBIT,
                            dayStart, dayEnd).compareTo(rule.dailyDebitLimit()) > 0) {
                throw conflict("BALANCE_CHANNEL_DEBIT_LIMIT_EXCEEDED", "error.balance.channel_debit_limit_exceeded");
            }
            if (rule.dailyTransactionCountLimit() != null && count > rule.dailyTransactionCountLimit()) {
                throw conflict("BALANCE_CHANNEL_TRANSACTION_COUNT_LIMIT_EXCEEDED",
                        "error.balance.channel_transaction_count_limit_exceeded");
            }
        }
    }

    private CustomerAccountBalanceSnapshot calculate(CustomerAccountRecord account, Instant now) {
        CustomerAccountBalancePolicy policy = balances.findPolicy(account.accountId()).orElseThrow(() ->
                conflict("BALANCE_POLICY_MISSING", "error.balance.policy_missing"));
        BigDecimal accounting = ledger.customerAccountSubledgerBalance(account.accountId(), account.baseCurrency());
        BigDecimal subledger = ledger.customerSubledgersTotal(account.ledgerControlAccountId(), account.baseCurrency());
        BigDecimal generalLedger = ledger.generalLedgerBalance(account.ledgerControlAccountId(), account.baseCurrency());
        if (subledger.compareTo(generalLedger) != 0) {
            throw conflict("CUSTOMER_ACCOUNT_RECONCILIATION_FAILED", "error.accounts.reconciliation_failed");
        }
        BigDecimal held = balances.sumActiveReservations(account.accountId(), account.baseCurrency(), now);
        BigDecimal available = accounting.add(policy.overdraftLimit()).subtract(held);
        return new CustomerAccountBalanceSnapshot(account.accountId(), account.baseCurrency(), accounting,
                held, policy.overdraftLimit(), available, now);
    }

    private int expireDue(CustomerAccountRecord account, Instant now) {
        int count = 0;
        for (UUID reservationId : balances.findExpiredActive(account.accountId(), now)) {
            CustomerAccountBalanceReservation expired = balances.findReservation(reservationId, true).orElse(null);
            if (expired != null && balances.expireReservation(reservationId, now) == 1) {
                auditEvents.record(AuditEventDraft.system("BALANCE.RESERVATION_EXPIRED", "BALANCE_EXPIRY",
                        reservationId, "ACCOUNT_RESERVATION", reservationId, account.accountId(),
                        ReservationStatus.ACTIVE.name(), ReservationStatus.EXPIRED.name(), AuditOutcome.SUCCESS,
                        "EXPIRY_REACHED", "RESERVATION_EXPIRED", null));
                count++;
            }
        }
        return count;
    }

    private void validateCapturePosting(CustomerAccountBalanceReservation reservation,
            CustomerAccountRecord account, UUID ledgerEntryId) {
        LedgerAccountPostingSnapshot line = ledger.findAccountLine(ledgerEntryId, account.ledgerControlAccountId())
                .orElseThrow(() -> conflict("BALANCE_CAPTURE_INVALID", "error.balance.capture_invalid"));
        if (line.status() != LedgerEntryStatus.POSTED || !"CUSTOMER_ACCOUNT".equals(line.sourceCode())
                || !account.accountId().equals(line.sourceId()) || line.reversalOfEntryId() != null
                || !reservation.currencyCode().equals(line.currencyCode()) || line.side() != LedgerLineSide.DEBIT
                || line.matchingLineCount() != 1 || line.amount().compareTo(reservation.amount()) != 0) {
            throw conflict("BALANCE_CAPTURE_INVALID", "error.balance.capture_invalid");
        }
    }

    private IdempotencyClaim claimIdempotency(
            String keyHash, String operation, String requestHash, UUID reservationId) {
        int inserted = balances.insertIdempotency(keyHash, operation, requestHash, reservationId);
        CustomerAccountBalanceRepository.IdempotencyRecord record = balances.findIdempotencyForUpdate(keyHash)
                .orElseThrow(() -> conflict("BALANCE_IDEMPOTENCY_CONFLICT", "error.balance.idempotency_conflict"));
        if (!record.operationType().equals(operation) || !record.requestHash().equals(requestHash)
                || (!"RESERVE".equals(operation) && !reservationId.equals(record.reservationId()))) {
            throw conflict("BALANCE_IDEMPOTENCY_CONFLICT", "error.balance.idempotency_conflict");
        }
        return new IdempotencyClaim(record, inserted == 1);
    }

    private CustomerAccountBalanceReservation reservation(UUID id) {
        return balances.findReservation(id, false).orElseThrow(() ->
                conflict("BALANCE_RESERVATION_NOT_FOUND", "error.balance.reservation_not_found"));
    }

    private CustomerAccountRecord requireAccount(UUID accountId, boolean lock) {
        if (accountId == null) {
            throw notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found");
        }
        return accounts.findAccount(accountId, lock).orElseThrow(() ->
                notFound("CUSTOMER_ACCOUNT_NOT_FOUND", "error.accounts.account_not_found"));
    }

    private IdentityPrincipal requireActor(String ownAuthority, String anyAuthority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("An authenticated account-balance actor is required");
        }
        boolean permitted = hasAuthority(authentication, ownAuthority)
                || (anyAuthority != null && hasAuthority(authentication, anyAuthority));
        if (!permitted) {
            throw new AccessDeniedException("The required account-balance authority is missing");
        }
        if (!privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT")
                || !privacy.mayAccess(authentication, "CUSTOMER_ACCOUNT_BALANCE")) {
            throw new AccessDeniedException("The account data classification does not allow this operation");
        }
        return principal;
    }

    private void requireOwnershipOrAny(IdentityPrincipal actor, CustomerAccountRecord account,
            String ownAuthority, String anyAuthority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (hasAuthority(authentication, anyAuthority)) {
            return;
        }
        if (!hasAuthority(authentication, ownAuthority) || !actor.getUserId().equals(account.ownerIdentityUserId())) {
            throw new AccessDeniedException("The account is not visible to this identity");
        }
    }

    private boolean hasAuthority(Authentication authentication, String required) {
        return authentication != null && required != null && authentication.getAuthorities().stream()
                .anyMatch(a -> required.equals(a.getAuthority()));
    }

    private void validateReservationInput(BigDecimal amount, String currency, String reason,
            String sourceType, UUID sourceId, String key) {
        if (amount == null || amount.signum() <= 0 || currency == null || !CURRENCY.matcher(currency).matches()
                || reason == null || !REASON.matcher(reason).matches() || sourceType == null
                || !SOURCE.matcher(sourceType).matches() || sourceId == null || key == null
                || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw badRequest("BALANCE_RESERVATION_INVALID", "error.balance.reservation_invalid");
        }
    }

    private void validateTransitionInput(UUID reservationId, String reasonCode, String key) {
        if (reservationId == null || reasonCode == null || !REASON.matcher(reasonCode).matches()
                || key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw badRequest("BALANCE_RESERVATION_INVALID", "error.balance.reservation_invalid");
        }
    }

    private String hashRequiredKey(String key) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw badRequest("BALANCE_IDEMPOTENCY_KEY_INVALID", "error.balance.idempotency_key_invalid");
        }
        return digest(key);
    }

    private BigDecimal exactAmount(BigDecimal amount, int fractionDigits) {
        try {
            BigDecimal exact = amount.setScale(fractionDigits, java.math.RoundingMode.UNNECESSARY);
            if (exact.signum() <= 0 || exact.precision() > 30) {
                throw new ArithmeticException("out of range");
            }
            return exact;
        } catch (ArithmeticException exception) {
            throw badRequest("BALANCE_RESERVATION_INVALID", "error.balance.reservation_invalid");
        }
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record IdempotencyClaim(CustomerAccountBalanceRepository.IdempotencyRecord record, boolean created) {
    }

    private static CustomerAccountException badRequest(String code, String key) {
        return new CustomerAccountException(HttpStatus.BAD_REQUEST, code, key);
    }

    private static CustomerAccountException conflict(String code, String key) {
        return new CustomerAccountException(HttpStatus.CONFLICT, code, key);
    }

    private static CustomerAccountException notFound(String code, String key) {
        return new CustomerAccountException(HttpStatus.NOT_FOUND, code, key);
    }
}
