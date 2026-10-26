package com.example.platform.transfer.application;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.domain.CustomerAccountLedgerMovementRecord;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.balance.application.CustomerAccountBalanceService;
import com.example.platform.balance.domain.CustomerAccountBalanceReservation;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.kyc.application.KycAccountEligibilityQuery;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.ledger.domain.LedgerEntryRecord;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.compliance.persistence.ComplianceRepository;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import com.example.platform.transfer.domain.InternalTransferException;
import com.example.platform.transfer.domain.InternalTransferRecord;
import com.example.platform.transfer.domain.InternalTransferStatus;
import com.example.platform.transfer.persistence.InternalTransferRepository;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class InternalTransferService {
    private static final Logger LOGGER = LoggerFactory.getLogger(InternalTransferService.class);
    private static final String SOURCE_TYPE = "INTERNAL_TRANSFER";
    private static final String REASON = "INTERNAL_TRANSFER";
    private final InternalTransferRepository transfers;
    private final CustomerAccountRepository accounts;
    private final CustomerAccountBalanceService balances;
    private final KycAccountEligibilityQuery kyc;
    private final ComplianceRepository compliance;
    private final LedgerJournalService ledger;
    private final LedgerAccountPostingQueryService ledgerQueries;
    private final InternalTransferClearingAccountService clearing;
    private final AuditEventService audit;
    private final PrivacyAuthorizationPolicy privacy;
    private final TransactionTemplate requiresNew;

    public InternalTransferService(InternalTransferRepository transfers, CustomerAccountRepository accounts,
            CustomerAccountBalanceService balances, KycAccountEligibilityQuery kyc, ComplianceRepository compliance,
            LedgerJournalService ledger, LedgerAccountPostingQueryService ledgerQueries,
            InternalTransferClearingAccountService clearing, AuditEventService audit,
            PrivacyAuthorizationPolicy privacy, PlatformTransactionManager transactionManager) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.balances = balances;
        this.kyc = kyc;
        this.compliance = compliance;
        this.ledger = ledger;
        this.ledgerQueries = ledgerQueries;
        this.clearing = clearing;
        this.audit = audit;
        this.privacy = privacy;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public InternalTransferRecord create(InternalTransferCommand command) {
        IdentityPrincipal actor = requireActor("transaction:transfers:create");
        requireUnderlyingBalanceAuthorities();
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), "CUSTOMER_ACCOUNT_BALANCE")) {
            throw new AccessDeniedException("The transfer classification does not allow this action");
        }
        validateCommand(command);
        String keyHash = sha256(command.idempotencyKey());
        String requestHash = requestHash(command);
        InternalTransferRecord created = requiresNew.execute(status -> {
            lockAccountPair(command.sourceAccountId(), command.destinationAccountId());
            InternalTransferRecord proposed = new InternalTransferRecord(UUID.randomUUID(), command.sourceAccountId(),
                    command.destinationAccountId(), command.amount(), command.currencyCode(), InternalTransferStatus.INITIATED,
                    actor.getUserId(), Instant.now(), Instant.now(), null, null, null, null, null, null, null);
            if (transfers.insert(proposed, keyHash, requestHash) == 0) {
                InternalTransferRecord previous = transfers.findByKeyHash(keyHash, true).orElseThrow(() -> conflict(
                        "TRANSFER_IDEMPOTENCY_CONFLICT", "error.transfer.idempotency_conflict"));
                if (!transfers.requestHashEquals(previous.transferId(), requestHash)) {
                    throw conflict("TRANSFER_IDEMPOTENCY_CONFLICT", "error.transfer.idempotency_conflict");
                }
                if (!previous.createdByUserId().equals(actor.getUserId()) && !hasAuthority("transaction:transfers:create:any")) {
                    throw new AccessDeniedException("The transfer idempotency key is not visible to this identity");
                }
                return previous;
            }
            recordAudit(actor.getUserId(), proposed, null, "INITIATED", AuditOutcome.SUCCESS, "TRANSFER_ACCEPTED");
            return proposed;
        });
        if (created.status() != InternalTransferStatus.INITIATED) {
            return created;
        }
        try {
            return requiresNew.execute(status -> executeInTransaction(created.transferId(), actor));
        } catch (InternalTransferException knownBusinessFailure) {
            return requiresNew.execute(status -> recordFailure(created.transferId(), actor.getUserId()));
        } catch (CustomerAccountException knownAccountFailure) {
            return requiresNew.execute(status -> recordFailure(created.transferId(), actor.getUserId()));
        } catch (LedgerException knownLedgerFailure) {
            return requiresNew.execute(status -> recordFailure(created.transferId(), actor.getUserId()));
        } catch (AccessDeniedException denied) {
            // Authorization failures are deterministic and must never be disguised as an ambiguous financial result.
            throw denied;
        } catch (RuntimeException ambiguousExecution) {
            // A database/commit failure may leave the outcome unknown. Do not mark the
            // transfer failed and never retry the financial work automatically. The
            // idempotency key will return the persisted state on the next read/replay.
            Throwable root = ambiguousExecution;
            SQLException sqlException = null;
            while (root.getCause() != null && root.getCause() != root) {
                if (root instanceof SQLException sql) sqlException = sql;
                root = root.getCause();
            }
            if (root instanceof SQLException sql) sqlException = sql;
            String causeCode = root instanceof CustomerAccountException accountFailure
                    ? accountFailure.code()
                    : root instanceof LedgerException ledgerFailure ? ledgerFailure.errorCode() : "N/A";
            LOGGER.warn("Transfer execution outcome is ambiguous; transferId={}, causeType={}, causeCode={}, sqlState={}",
                    created.transferId(), root.getClass().getSimpleName(),
                    causeCode, sqlException == null ? "N/A" : sqlException.getSQLState());
            return requiresNew.execute(status -> transfers.findById(created.transferId(), false).orElseThrow(() ->
                    notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found")));
        }
    }

    public InternalTransferRecord get(UUID transferId) {
        IdentityPrincipal actor = requireReadActor();
        InternalTransferRecord transfer = transfers.findById(transferId, false).orElseThrow(() ->
                notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found"));
        if (!transfer.createdByUserId().equals(actor.getUserId()) && !hasAuthority("transaction:transfers:read:any")) {
            throw new AccessDeniedException("The transfer is not visible to this identity");
        }
        return transfer;
    }

    private InternalTransferRecord executeInTransaction(UUID transferId, IdentityPrincipal actor) {
        InternalTransferRecord snapshot = transfers.findById(transferId, false).orElseThrow(() ->
                notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found"));
        LockedAccountPair locked = lockAccountPair(snapshot.sourceAccountId(), snapshot.destinationAccountId());
        InternalTransferRecord transfer = transfers.findById(transferId, true).orElseThrow(() ->
                notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found"));
        if (transfer.status() != InternalTransferStatus.INITIATED) return transfer;
        if (transfers.markProcessing(transferId) != 1) throw conflict("TRANSFER_STATE_INVALID", "error.transfer.state_invalid");
        recordAudit(actor.getUserId(), transfer, "INITIATED", "PROCESSING", AuditOutcome.SUCCESS, "TRANSFER_PROCESSING");

        CustomerAccountRecord source = locked.first().accountId().equals(transfer.sourceAccountId())
                ? locked.first() : locked.second();
        CustomerAccountRecord destination = locked.first().accountId().equals(transfer.destinationAccountId())
                ? locked.first() : locked.second();
        validateAccounts(source, destination, actor, transfer.currencyCode());
        UUID clearingAccount = clearing.getOrCreate(transfer.currencyCode(), actor.getUserId());

        CustomerAccountBalanceReservation reservation = balances.createReservation(source.accountId(), transfer.amount(),
                transfer.currencyCode(), REASON, SOURCE_TYPE, transfer.transferId(), null,
                "transfer-reserve-" + transfer.transferId());
        LedgerEntryRecord debit = ledger.createAndPostInternal(new JournalDraft(transfer.currencyCode(),
                "CUSTOMER_ACCOUNT", source.accountId(), REASON,
                java.util.List.of(new JournalLineDraft(source.ledgerControlAccountId(), LedgerLineSide.DEBIT, transfer.amount(), REASON),
                        new JournalLineDraft(clearingAccount, LedgerLineSide.CREDIT, transfer.amount(), REASON))),
                "transfer-debit-" + transfer.transferId(), actor.getUserId(), false);
        balances.captureReservation(reservation.reservationId(), debit.entryId(), REASON,
                "transfer-capture-" + transfer.transferId());
        balances.assertChannelBranchLimits(source.accountId(), "INTERNAL", debit.entryId());

        LedgerEntryRecord credit = ledger.createAndPostInternal(new JournalDraft(transfer.currencyCode(),
                "CUSTOMER_ACCOUNT", destination.accountId(), REASON,
                java.util.List.of(new JournalLineDraft(clearingAccount, LedgerLineSide.DEBIT, transfer.amount(), REASON),
                        new JournalLineDraft(destination.ledgerControlAccountId(), LedgerLineSide.CREDIT, transfer.amount(), REASON))),
                "transfer-credit-" + transfer.transferId(), actor.getUserId(), false);
        linkSubledgerMovements(source, destination, debit, credit, transfer);
        balances.assertAvailableAfterPosting(source.accountId());
        balances.assertAvailableAfterPosting(destination.accountId());
        balances.assertChannelBranchLimits(destination.accountId(), "INTERNAL", credit.entryId());
        if (transfers.markCompleted(transfer.transferId(), reservation.reservationId(), debit.entryId(), credit.entryId()) != 1) {
            throw conflict("TRANSFER_STATE_INVALID", "error.transfer.state_invalid");
        }
        recordAudit(actor.getUserId(), transfer, "PROCESSING", "COMPLETED", AuditOutcome.SUCCESS, "TRANSFER_COMPLETED");
        return transfers.findById(transfer.transferId(), false).orElseThrow();
    }

    private void linkSubledgerMovements(CustomerAccountRecord source, CustomerAccountRecord destination,
            LedgerEntryRecord debit, LedgerEntryRecord credit, InternalTransferRecord transfer) {
        accounts.insertMovement(new CustomerAccountLedgerMovementRecord(UUID.randomUUID(), source.accountId(),
                debit.entryId(), null, transfer.currencyCode(), "DEBIT", transfer.amount()));
        accounts.insertMovement(new CustomerAccountLedgerMovementRecord(UUID.randomUUID(), destination.accountId(),
                credit.entryId(), null, transfer.currencyCode(), "CREDIT", transfer.amount()));
        if (ledgerQueries.customerSubledgersTotal(source.ledgerControlAccountId(), transfer.currencyCode())
                .compareTo(ledgerQueries.generalLedgerBalance(source.ledgerControlAccountId(), transfer.currencyCode())) != 0
                || ledgerQueries.customerSubledgersTotal(destination.ledgerControlAccountId(), transfer.currencyCode())
                .compareTo(ledgerQueries.generalLedgerBalance(destination.ledgerControlAccountId(), transfer.currencyCode())) != 0) {
            throw conflict("TRANSFER_RECONCILIATION_FAILED", "error.accounts.reconciliation_failed");
        }
    }

    private InternalTransferRecord recordFailure(UUID transferId, UUID actorId) {
        InternalTransferRecord snapshot = transfers.findById(transferId, false).orElseThrow(() ->
                notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found"));
        lockAccountPair(snapshot.sourceAccountId(), snapshot.destinationAccountId());
        InternalTransferRecord current = transfers.findById(transferId, true).orElseThrow(() ->
                notFound("TRANSFER_NOT_FOUND", "error.transfer.not_found"));
        if (current.status() == InternalTransferStatus.COMPLETED || current.status() == InternalTransferStatus.FAILED) return current;
        if (current.status() == InternalTransferStatus.INITIATED) {
            transfers.markProcessing(transferId);
            current = transfers.findById(transferId, true).orElseThrow();
        }
        if (transfers.markFailed(transferId, "TRANSFER_EXECUTION_FAILED") != 1) {
            throw conflict("TRANSFER_STATE_INVALID", "error.transfer.state_invalid");
        }
        recordAudit(actorId, current, "PROCESSING", "FAILED", AuditOutcome.FAILURE, "TRANSFER_EXECUTION_FAILED");
        return transfers.findById(transferId, false).orElseThrow();
    }

    private CustomerAccountRecord lockAccount(UUID id) {
        return accounts.findAccount(id, true).orElseThrow(() -> notFound("TRANSFER_ACCOUNT_NOT_FOUND", "error.transfer.account_not_found"));
    }

    private LockedAccountPair lockAccountPair(UUID sourceAccountId, UUID destinationAccountId) {
        UUID firstId = sourceAccountId.compareTo(destinationAccountId) < 0 ? sourceAccountId : destinationAccountId;
        UUID secondId = firstId.equals(sourceAccountId) ? destinationAccountId : sourceAccountId;
        return new LockedAccountPair(lockAccount(firstId), lockAccount(secondId));
    }

    private record LockedAccountPair(CustomerAccountRecord first, CustomerAccountRecord second) { }

    private void validateAccounts(CustomerAccountRecord source, CustomerAccountRecord destination,
            IdentityPrincipal actor, String currency) {
        if (source.accountId().equals(destination.accountId())) throw conflict("TRANSFER_SELF_NOT_ALLOWED", "error.transfer.self_not_allowed");
        if (source.status() != CustomerAccountStatus.ACTIVE || destination.status() != CustomerAccountStatus.ACTIVE) {
            throw conflict("TRANSFER_ACCOUNT_NOT_ACTIVE", "error.transfer.account_not_active");
        }
        if (!currency.equals(source.baseCurrency()) || !currency.equals(destination.baseCurrency())) {
            throw conflict("TRANSFER_CURRENCY_MISMATCH", "error.transfer.currency_mismatch");
        }
        if (!hasAuthority("transaction:transfers:create:any") && !source.ownerIdentityUserId().equals(actor.getUserId())) {
            throw new AccessDeniedException("The source account is not owned by this identity");
        }
        if (!kyc.hasCurrentApprovedCase(source.customerProfileId()) || !kyc.hasCurrentApprovedCase(destination.customerProfileId())) {
            throw conflict("TRANSFER_KYC_REQUIRED", "error.transfer.kyc_required");
        }
        if (compliance.hasActiveRestriction(source.customerProfileId(), "OUTBOUND_TRANSFER")
                || compliance.hasActiveRestriction(source.customerProfileId(), "FULL_SERVICE")
                || compliance.hasActiveRestriction(destination.customerProfileId(), "FULL_SERVICE")) {
            throw conflict("TRANSFER_COMPLIANCE_RESTRICTED", "error.transfer.compliance_restricted");
        }
    }

    private void requireUnderlyingBalanceAuthorities() {
        if (!hasAuthority("accounts:balance:reserve:any") || !hasAuthority("accounts:balance:reservation:capture:any")) {
            throw new AccessDeniedException("Transfer execution requires balance reservation authorities");
        }
    }

    private IdentityPrincipal requireActor(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof IdentityPrincipal p)
                || !hasAuthority(authority)) throw new AccessDeniedException("The required transfer authority is missing");
        return p;
    }

    private IdentityPrincipal requireReadActor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal p)
                || (!hasAuthority("transaction:transfers:read:own") && !hasAuthority("transaction:transfers:read:any"))) {
            throw new AccessDeniedException("The required transfer read authority is missing");
        }
        return p;
    }

    private boolean hasAuthority(String code) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getAuthorities().stream().anyMatch(x -> code.equals(x.getAuthority()));
    }

    private void validateCommand(InternalTransferCommand c) {
        if (c == null || c.sourceAccountId() == null || c.destinationAccountId() == null || c.sourceAccountId().equals(c.destinationAccountId())
                || c.amount() == null || c.amount().signum() <= 0 || c.currencyCode() == null || !c.currencyCode().matches("[A-Z]{3}")
                || c.idempotencyKey() == null || !c.idempotencyKey().matches("[A-Za-z0-9._:-]{8,128}")) {
            throw badRequest("TRANSFER_REQUEST_INVALID", "error.transfer.request_invalid");
        }
    }

    private String requestHash(InternalTransferCommand c) {
        return sha256(String.join("|", c.sourceAccountId().toString(), c.destinationAccountId().toString(),
                c.amount().stripTrailingZeros().toPlainString(), c.currencyCode()));
    }

    private String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    private void recordAudit(UUID actor, InternalTransferRecord t, String previous, String next, AuditOutcome outcome, String code) {
        audit.record(AuditEventDraft.user(actor, "TRANSFER." + next, "INTERNAL_TRANSFER", t.transferId(),
                "INTERNAL_TRANSFER", t.transferId(), t.sourceAccountId(), previous, next, outcome, code, code));
    }

    private InternalTransferException badRequest(String code, String key) { return new InternalTransferException(HttpStatus.BAD_REQUEST, code, key); }
    private InternalTransferException conflict(String code, String key) { return new InternalTransferException(HttpStatus.CONFLICT, code, key); }
    private InternalTransferException notFound(String code, String key) { return new InternalTransferException(HttpStatus.NOT_FOUND, code, key); }
}
