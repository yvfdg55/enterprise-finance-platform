package com.example.platform.transactionengine.application;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.balance.application.CustomerAccountBalanceService;
import com.example.platform.balance.domain.CustomerAccountBalanceSnapshot;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.transactionengine.domain.FinancialOperationException;
import com.example.platform.transactionengine.domain.FinancialOperationRecord;
import com.example.platform.transactionengine.domain.FinancialOperationStatus;
import com.example.platform.transactionengine.domain.BankingChannel;
import com.example.platform.transactionengine.persistence.FinancialOperationRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class FinancialOperationService {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final String FAILURE_CODE = "OPERATION_EXECUTION_FAILED";

    private final FinancialOperationRepository operations;
    private final CustomerAccountRepository accounts;
    private final CustomerAccountBalanceService balances;
    private final LedgerCurrencyPolicyService currencies;
    private final AuditEventService auditEvents;
    private final PrivacyAuthorizationPolicy privacy;
    private final TransactionTemplate requiresNew;

    public FinancialOperationService(FinancialOperationRepository operations,
            CustomerAccountRepository accounts,
            CustomerAccountBalanceService balances,
            LedgerCurrencyPolicyService currencies,
            AuditEventService auditEvents,
            PrivacyAuthorizationPolicy privacy,
            PlatformTransactionManager transactionManager) {
        this.operations = operations;
        this.accounts = accounts;
        this.balances = balances;
        this.currencies = currencies;
        this.auditEvents = auditEvents;
        this.privacy = privacy;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Creates an immutable operation request. Replaying an identical key/payload returns the same record. */
    public FinancialOperationRecord initiate(FinancialOperationCommand command) {
        IdentityPrincipal actor = requireActor("transaction:operations:create");
        requirePrivacyAccess();
        return create(command, null, actor, "transaction:operations:create:any");
    }

    /** Recovery is explicit and creates one linked operation with a new idempotency key; failed side effects rolled back. */
    public FinancialOperationRecord initiateRecovery(UUID failedOperationId, FinancialOperationCommand command) {
        IdentityPrincipal actor = requireActor("transaction:operations:retry");
        requirePrivacyAccess();
        FinancialOperationRecord failed = operations.findById(failedOperationId, false)
                .orElseThrow(this::notFound);
        if (failed.status() != FinancialOperationStatus.FAILED) {
            throw conflict("TRANSACTION_OPERATION_RECOVERY_INVALID", "error.transaction_engine.recovery_invalid");
        }
        NormalizedCommand normalized = normalize(command);
        if (!sameRequest(failed, normalized)) {
            throw conflict("TRANSACTION_OPERATION_RECOVERY_INVALID", "error.transaction_engine.recovery_invalid");
        }
        requireSameOwnerOrAny(actor, failed, "transaction:operations:retry:any");
        return createNormalized(command, normalized, failedOperationId, actor, "transaction:operations:retry:any");
    }

    /**
     * Executes local ledger/balance work in one REQUIRES_NEW database transaction. PROCESSING, all local effects,
     * COMPLETED and their audit events commit together. On failure they all roll back, then a separate transaction
     * records the sanitized FAILED state. A repeated call returns the prior terminal result without invoking work.
     */
    public FinancialOperationRecord execute(UUID operationId, FinancialOperationWork work) {
        IdentityPrincipal actor = requireActor("transaction:operations:process");
        requirePrivacyAccess();
        if (operationId == null || work == null) {
            throw badRequest("TRANSACTION_OPERATION_INVALID", "error.transaction_engine.operation_invalid");
        }
        try {
            return requiresNew.execute(status -> executeInTransaction(operationId, work, actor));
        } catch (WorkFailure failure) {
            return recordFailure(operationId, actor);
        }
    }

    public FinancialOperationRecord get(UUID operationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean readAny = hasAuthority(authentication, "transaction:operations:read:any");
        boolean readOwn = hasAuthority(authentication, "transaction:operations:read:own");
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal actor) || (!readAny && !readOwn)) {
            throw new AccessDeniedException("A permitted financial-operation reader is required");
        }
        FinancialOperationRecord operation = operations.findById(operationId, false).orElseThrow(this::notFound);
        requirePrivacyAccess();
        if (!readAny && !operation.createdByUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The financial operation is not visible to this identity");
        }
        return operation;
    }

    private FinancialOperationRecord executeInTransaction(UUID operationId, FinancialOperationWork work,
            IdentityPrincipal actor) {
        FinancialOperationRecord operation = operations.findById(operationId, true).orElseThrow(this::notFound);
        if (operation.status() == FinancialOperationStatus.COMPLETED
                || operation.status() == FinancialOperationStatus.FAILED
                || operation.status() == FinancialOperationStatus.REVERSED) {
            return operation;
        }
        if (operation.status() != FinancialOperationStatus.INITIATED || operations.markProcessing(operationId) != 1) {
            throw conflict("TRANSACTION_OPERATION_STATE_INVALID", "error.transaction_engine.state_invalid");
        }
        recordState(actor.getUserId(), operation, FinancialOperationStatus.INITIATED,
                FinancialOperationStatus.PROCESSING, AuditOutcome.SUCCESS, "EXECUTION_STARTED", "PROCESSING");
        try {
            CustomerAccountRecord account = accounts.findAccount(operation.customerAccountId(), true)
                    .orElseThrow(() -> conflict("TRANSACTION_OPERATION_ACCOUNT_INVALID",
                            "error.transaction_engine.account_invalid"));
            if (account.status() != CustomerAccountStatus.ACTIVE) {
                throw conflict("TRANSACTION_OPERATION_ACCOUNT_INACTIVE", "error.transaction_engine.account_inactive");
            }
            if (!account.baseCurrency().equals(operation.currencyCode())) {
                throw conflict("TRANSACTION_OPERATION_CURRENCY_MISMATCH", "error.transaction_engine.currency_mismatch");
            }
            LedgerCurrencyPolicy currency = currencies.requireConfigured(operation.currencyCode());
            BigDecimal exactAmount = normalizeAmount(operation.amount(), currency);
            if (exactAmount.compareTo(operation.amount()) != 0) {
                throw conflict("TRANSACTION_OPERATION_INVALID", "error.transaction_engine.operation_invalid");
            }
            CustomerAccountBalanceSnapshot snapshot = balances.readBalance(operation.customerAccountId());
            if (operation.requiresAvailableFunds() && snapshot.availableBalance().compareTo(operation.amount()) < 0) {
                throw conflict("TRANSACTION_OPERATION_INSUFFICIENT_AVAILABLE",
                        "error.transaction_engine.insufficient_available");
            }
            FinancialOperationResult result = work.execute(new FinancialOperationContext(operation, snapshot));
            balances.assertChannelBranchLimits(operation.customerAccountId(), operation.channelCode(),
                    result == null ? null : result.ledgerEntryId());
            validateResult(operation, result);
            if (operations.markCompleted(operationId, result.ledgerEntryId(), result.reservationId(), result.resultCode()) != 1) {
                throw conflict("TRANSACTION_OPERATION_STATE_INVALID", "error.transaction_engine.state_invalid");
            }
            recordState(actor.getUserId(), operation, FinancialOperationStatus.PROCESSING,
                    FinancialOperationStatus.COMPLETED, AuditOutcome.SUCCESS, "EXECUTION_COMMITTED",
                    result.resultCode(), result.ledgerEntryId());
            return operations.findById(operationId, false).orElseThrow(this::notFound);
        } catch (AccessDeniedException denied) {
            // Authorization failures must roll back without changing the operation state.
            throw denied;
        } catch (RuntimeException exception) {
            // Do not persist exception text, SQL details, stack traces, or user-provided data.
            throw new WorkFailure();
        }
    }

    private FinancialOperationRecord recordFailure(UUID operationId, IdentityPrincipal actor) {
        return requiresNew.execute(status -> {
            FinancialOperationRecord current = operations.findById(operationId, true).orElseThrow(this::notFound);
            if (current.status() == FinancialOperationStatus.COMPLETED
                    || current.status() == FinancialOperationStatus.FAILED
                    || current.status() == FinancialOperationStatus.REVERSED) {
                return current;
            }
            if (current.status() != FinancialOperationStatus.INITIATED || operations.markProcessing(operationId) != 1) {
                throw conflict("TRANSACTION_OPERATION_STATE_INVALID", "error.transaction_engine.state_invalid");
            }
            recordState(actor.getUserId(), current, FinancialOperationStatus.INITIATED,
                    FinancialOperationStatus.PROCESSING, AuditOutcome.SUCCESS, "EXECUTION_ATTEMPTED", "PROCESSING");
            if (operations.markFailed(operationId, FAILURE_CODE) != 1) {
                throw conflict("TRANSACTION_OPERATION_STATE_INVALID", "error.transaction_engine.state_invalid");
            }
            recordState(actor.getUserId(), current, FinancialOperationStatus.PROCESSING,
                    FinancialOperationStatus.FAILED, AuditOutcome.FAILURE, FAILURE_CODE, FAILURE_CODE);
            return operations.findById(operationId, false).orElseThrow(this::notFound);
        });
    }

    private FinancialOperationRecord create(FinancialOperationCommand command, UUID recoveryOf,
            IdentityPrincipal actor, String createAnyAuthority) {
        NormalizedCommand normalized = normalize(command);
        return createNormalized(command, normalized, recoveryOf, actor, createAnyAuthority);
    }

    private FinancialOperationRecord createNormalized(FinancialOperationCommand command,
            NormalizedCommand normalized, UUID recoveryOf, IdentityPrincipal actor) {
        return createNormalized(command, normalized, recoveryOf, actor, "transaction:operations:create:any");
    }

    private FinancialOperationRecord createNormalized(FinancialOperationCommand command,
            NormalizedCommand normalized, UUID recoveryOf, IdentityPrincipal actor, String createAnyAuthority) {
        return requiresNew.execute(status -> createNormalizedInTransaction(
                command, normalized, recoveryOf, actor, createAnyAuthority));
    }

    private FinancialOperationRecord createNormalizedInTransaction(FinancialOperationCommand command,
            NormalizedCommand normalized, UUID recoveryOf, IdentityPrincipal actor, String createAnyAuthority) {
        String keyHash = sha256(command.idempotencyKey());
        String requestHash = requestHash(normalized, recoveryOf);
        UUID operationId = UUID.randomUUID();
        FinancialOperationRecord proposed = new FinancialOperationRecord(operationId, normalized.operationType(),
                FinancialOperationStatus.INITIATED, normalized.sourceType(), normalized.sourceId(),
                normalized.referenceType(), normalized.referenceId(), recoveryOf, normalized.customerAccountId(),
                normalized.amount(), normalized.currencyCode(), normalized.requiresAvailableFunds(),
                normalized.requestFingerprint(), actor.getUserId(), 0, java.time.Instant.now(), java.time.Instant.now(),
                null, null, null, null, null, null, null, null, null, normalized.channelCode());
        try {
            int inserted = operations.insert(proposed, keyHash, requestHash);
            if (inserted == 0) {
                FinancialOperationRecord previous = operations.findByIdempotencyHash(keyHash, true)
                        .orElseThrow(() -> conflict("TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT",
                                "error.transaction_engine.idempotency_conflict"));
                if (!operationsRequestMatches(previous, normalized, recoveryOf, requestHash)) {
                    throw conflict("TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT",
                            "error.transaction_engine.idempotency_conflict");
                }
                if (!previous.createdByUserId().equals(actor.getUserId())
                        && !hasAuthority(SecurityContextHolder.getContext().getAuthentication(), createAnyAuthority)) {
                    throw new AccessDeniedException("The operation idempotency key is not visible to this identity");
                }
                return previous;
            }
            FinancialOperationRecord created = operations.findById(operationId, false).orElseThrow(this::notFound);
            recordState(actor.getUserId(), created, null, FinancialOperationStatus.INITIATED,
                    AuditOutcome.SUCCESS, "OPERATION_ACCEPTED", "INITIATED");
            return created;
        } catch (DataIntegrityViolationException exception) {
            throw conflict("TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT",
                    "error.transaction_engine.idempotency_conflict");
        }
    }

    private void validateResult(FinancialOperationRecord operation, FinancialOperationResult result) {
        if (result == null || result.ledgerEntryId() == null || !validCode(result.resultCode())
                || (operation.requiresAvailableFunds() && result.reservationId() == null)
                || (!operation.requiresAvailableFunds() && result.reservationId() != null)
                || !operations.isMatchingPostedAccountEntry(result.ledgerEntryId(), operation.customerAccountId(),
                        operation.amount(), operation.currencyCode())
                || (operation.requiresAvailableFunds() && !operations.isMatchingReservation(
                        result.reservationId(), operation.customerAccountId(), operation.operationId(),
                        operation.amount(), operation.currencyCode(), result.ledgerEntryId(), true))) {
            throw conflict("TRANSACTION_OPERATION_RESULT_INVALID", "error.transaction_engine.result_invalid");
        }
    }

    private NormalizedCommand normalize(FinancialOperationCommand command) {
        if (command == null || !validCode(command.operationType()) || !validCode(command.sourceType())
                || command.sourceId() == null || command.customerAccountId() == null
                || command.currencyCode() == null || !command.currencyCode().matches("[A-Z]{3}")
                || command.amount() == null || command.amount().signum() <= 0
                || !SHA256.matcher(command.requestFingerprint() == null ? "" : command.requestFingerprint()).matches()
                || command.idempotencyKey() == null || !IDEMPOTENCY_KEY.matcher(command.idempotencyKey()).matches()
                || ((command.referenceType() == null) != (command.referenceId() == null))
                || (command.referenceType() != null && !validCode(command.referenceType()))
                || !validChannel(command.channelCode())) {
            throw badRequest("TRANSACTION_OPERATION_INVALID", "error.transaction_engine.operation_invalid");
        }
        LedgerCurrencyPolicy policy = currencies.requireConfigured(command.currencyCode());
        BigDecimal amount = normalizeAmount(command.amount(), policy);
        return new NormalizedCommand(command.operationType(), command.sourceType(), command.sourceId(),
                command.referenceType(), command.referenceId(), command.customerAccountId(), amount,
                command.currencyCode(), command.requiresAvailableFunds(), command.requestFingerprint(),
                normalizedChannel(command.channelCode()));
    }

    private boolean validChannel(String channelCode) {
        try {
            BankingChannel.valueOf(channelCode == null ? "" : channelCode);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String normalizedChannel(String channelCode) {
        return BankingChannel.valueOf(channelCode).name();
    }

    private BigDecimal normalizeAmount(BigDecimal amount, LedgerCurrencyPolicy policy) {
        try {
            BigDecimal normalized = amount.setScale(policy.fractionDigits(), policy.roundingMode());
            if (normalized.signum() <= 0 || normalized.precision() > 30) {
                throw badRequest("TRANSACTION_OPERATION_INVALID", "error.transaction_engine.operation_invalid");
            }
            return normalized;
        } catch (ArithmeticException exception) {
            throw badRequest("TRANSACTION_OPERATION_INVALID", "error.transaction_engine.operation_invalid");
        }
    }

    private boolean sameRequest(FinancialOperationRecord failed, NormalizedCommand proposed) {
        return failed.operationType().equals(proposed.operationType())
                && failed.sourceType().equals(proposed.sourceType()) && failed.sourceId().equals(proposed.sourceId())
                && java.util.Objects.equals(failed.referenceType(), proposed.referenceType())
                && java.util.Objects.equals(failed.referenceId(), proposed.referenceId())
                && failed.customerAccountId().equals(proposed.customerAccountId())
                && failed.amount().compareTo(proposed.amount()) == 0
                && failed.currencyCode().equals(proposed.currencyCode())
                && failed.requiresAvailableFunds() == proposed.requiresAvailableFunds()
                && failed.channelCode().equals(proposed.channelCode())
                && failed.requestFingerprint().equals(proposed.requestFingerprint());
    }

    private boolean operationsRequestMatches(FinancialOperationRecord previous, NormalizedCommand proposed,
            UUID recoveryOf, String requestHash) {
        return previous.status() != null && previous.operationType().equals(proposed.operationType())
                && previous.sourceType().equals(proposed.sourceType()) && previous.sourceId().equals(proposed.sourceId())
                && java.util.Objects.equals(previous.referenceType(), proposed.referenceType())
                && java.util.Objects.equals(previous.referenceId(), proposed.referenceId())
                && java.util.Objects.equals(previous.recoveryOfOperationId(), recoveryOf)
                && previous.customerAccountId().equals(proposed.customerAccountId())
                && previous.amount().compareTo(proposed.amount()) == 0
                && previous.currencyCode().equals(proposed.currencyCode())
                && previous.requiresAvailableFunds() == proposed.requiresAvailableFunds()
                && previous.channelCode().equals(proposed.channelCode())
                && previous.requestFingerprint().equals(proposed.requestFingerprint())
                && operationsRequestHashMatches(previous.operationId(), requestHash);
    }

    private boolean operationsRequestHashMatches(UUID operationId, String expectedHash) {
        // The request hash is deliberately not exposed on the domain record; compare through a repository query.
        return operations.requestHashEquals(operationId, expectedHash);
    }

    private String requestHash(NormalizedCommand command, UUID recoveryOf) {
        String canonical = String.join("|", command.operationType(), command.sourceType(), command.sourceId().toString(),
                command.referenceType() == null ? "" : command.referenceType(),
                command.referenceId() == null ? "" : command.referenceId().toString(),
                recoveryOf == null ? "" : recoveryOf.toString(), command.customerAccountId().toString(),
                command.amount().stripTrailingZeros().toPlainString(), command.currencyCode(),
                Boolean.toString(command.requiresAvailableFunds()), command.requestFingerprint(), command.channelCode());
        return sha256(canonical);
    }

    private void recordState(UUID actorId, FinancialOperationRecord operation,
            FinancialOperationStatus previous, FinancialOperationStatus next, AuditOutcome outcome,
            String reasonCode, String resultCode) {
        recordState(actorId, operation, previous, next, outcome, reasonCode, resultCode, operation.ledgerEntryId());
    }

    private void recordState(UUID actorId, FinancialOperationRecord operation,
            FinancialOperationStatus previous, FinancialOperationStatus next, AuditOutcome outcome,
            String reasonCode, String resultCode, UUID relatedSubjectId) {
        auditEvents.record(AuditEventDraft.user(actorId,
                "TRANSACTION_OPERATION." + next.name(), "TRANSACTION_ENGINE", operation.operationId(),
                "FINANCIAL_OPERATION", operation.operationId(), relatedSubjectId,
                previous == null ? null : previous.name(), next.name(), outcome, reasonCode, resultCode));
    }

    private IdentityPrincipal requireActor(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)
                || !hasAuthority(authentication, authority)) {
            throw new AccessDeniedException("A permitted financial-operation actor is required");
        }
        return principal;
    }

    private void requirePrivacyAccess() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!privacy.mayAccess(authentication, "TRANSACTION_OPERATION")) {
            throw new AccessDeniedException("The operation classification does not allow this action");
        }
    }

    private void requireSameOwnerOrAny(IdentityPrincipal actor, FinancialOperationRecord operation, String anyAuthority) {
        if (!operation.createdByUserId().equals(actor.getUserId())
                && !hasAuthority(SecurityContextHolder.getContext().getAuthentication(), anyAuthority)) {
            throw new AccessDeniedException("The operation is not visible to this identity");
        }
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication != null && authority != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private boolean validCode(String value) {
        return value != null && CODE.matcher(value).matches();
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private FinancialOperationException badRequest(String code, String key) {
        return new FinancialOperationException(HttpStatus.BAD_REQUEST, code, key);
    }

    private FinancialOperationException conflict(String code, String key) {
        return new FinancialOperationException(HttpStatus.CONFLICT, code, key);
    }

    private FinancialOperationException notFound() {
        return new FinancialOperationException(HttpStatus.NOT_FOUND, "TRANSACTION_OPERATION_NOT_FOUND",
                "error.transaction_engine.not_found");
    }

    private record NormalizedCommand(String operationType, String sourceType, UUID sourceId,
            String referenceType, UUID referenceId, UUID customerAccountId, BigDecimal amount,
            String currencyCode, boolean requiresAvailableFunds, String requestFingerprint, String channelCode) {
    }

    private static final class WorkFailure extends RuntimeException {
    }
}
