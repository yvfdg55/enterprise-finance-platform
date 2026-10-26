package com.example.platform.ledger.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.api.error.TraceIdFilter;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditActorMode;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerCurrencyPolicy;
import com.example.platform.ledger.domain.LedgerEntryRecord;
import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.ledger.domain.LedgerLineRecord;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.ledger.persistence.LedgerAccountRepository;
import com.example.platform.ledger.persistence.LedgerCurrencyPolicyRepository;
import com.example.platform.ledger.persistence.LedgerJournalRepository;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerJournalService {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private final LedgerJournalRepository entries;
    private final LedgerAccountRepository accounts;
    private final LedgerCurrencyPolicyRepository currencyPolicies;
    private final AuditEventService auditEvents;
    private final ApplicationEventPublisher events;

    public LedgerJournalService(LedgerJournalRepository entries,
            LedgerAccountRepository accounts,
            LedgerCurrencyPolicyRepository currencyPolicies,
            AuditEventService auditEvents,
            ApplicationEventPublisher events) {
        this.entries = entries;
        this.accounts = accounts;
        this.currencyPolicies = currencyPolicies;
        this.auditEvents = auditEvents;
        this.events = events;
    }

    @Transactional
    public LedgerEntryRecord createDraft(JournalDraft draft) {
        UUID actorId = LedgerAuthorization.require("ledger:entries:create");
        NormalizedDraft normalized = normalize(draft);
        validateAccounts(normalized.lines(), false, false);
        LedgerEntryRecord entry = insertDraft(normalized, actorId, null);
        recordCreated(actorId, entry);
        return load(entry.entryId());
    }

    @Transactional
    public LedgerEntryRecord replaceDraftLines(UUID entryId, List<JournalLineDraft> requestedLines) {
        UUID actorId = LedgerAuthorization.require("ledger:entries:create");
        LedgerEntryRecord entry = entries.findEntry(entryId, true).orElseThrow(() -> entryNotFound());
        if (entry.status() != LedgerEntryStatus.DRAFT || !actorId.equals(entry.createdByUserId())) {
            throw entryStateInvalid();
        }
        LedgerCurrencyPolicy policy = requirePolicy(entry.currencyCode());
        List<LedgerLineRecord> normalizedLines = normalizeLines(requestedLines, policy);
        validateAccounts(normalizedLines, false, false);
        entries.deleteDraftLines(entryId);
        entries.insertLines(entryId, entry.currencyCode(), normalizedLines);
        auditEvents.record(AuditEventDraft.user(actorId, "LEDGER.ENTRY_DRAFT_UPDATED", "LEDGER",
                entryId, "LEDGER_ENTRY", entryId, null, "DRAFT", "DRAFT",
                AuditOutcome.SUCCESS, entry.reasonCode(), "DRAFT_UPDATED"));
        return load(entryId);
    }

    @Transactional
    public LedgerEntryRecord postDraft(UUID entryId, String idempotencyKey) {
        UUID actorId = LedgerAuthorization.require("ledger:entries:post");
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = digest("POST_DRAFT|" + entryId);
        LedgerEntryRecord previous = claimOrReturn(keyHash, requestHash);
        if (previous != null) {
            return previous;
        }
        LedgerEntryRecord entry = entries.findEntry(entryId, true).orElseThrow(() -> entryNotFound());
        if (entry.status() != LedgerEntryStatus.DRAFT) {
            throw entryStateInvalid();
        }
        List<LedgerLineRecord> lines = entries.findLines(entryId);
        validateBalanced(lines, requirePolicy(entry.currencyCode()));
        validateAccounts(lines, true, false);
        postEntry(entry, lines, actorId);
        linkIdempotency(keyHash, entryId);
        recordPosted(actorId, entry, null);
        return load(entryId);
    }

    @Transactional
    public LedgerEntryRecord createAndPost(JournalDraft draft, String idempotencyKey) {
        UUID actorId = LedgerAuthorization.require("ledger:entries:create");
        LedgerAuthorization.require("ledger:entries:post");
        NormalizedDraft normalized = normalize(draft);
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = hashDraft(normalized);
        LedgerEntryRecord previous = claimOrReturn(keyHash, requestHash);
        if (previous != null) {
            return previous;
        }
        validateBalanced(normalized.lines(), normalized.policy());
        validateAccounts(normalized.lines(), true, false);
        LedgerEntryRecord entry = insertDraft(normalized, actorId, null);
        recordCreated(actorId, entry);
        postEntry(entry, normalized.lines(), actorId);
        linkIdempotency(keyHash, entry.entryId());
        recordPosted(actorId, entry, null);
        return load(entry.entryId());
    }

    /** Internal trusted caller used by the atomic transfer workflow; all ledger validation remains unchanged. */
    @Transactional
    public LedgerEntryRecord createAndPostInternal(JournalDraft draft, String idempotencyKey, UUID actorId) {
        return createAndPostInternal(draft, idempotencyKey, actorId, true);
    }

    /** Internal variant for workflows that link several posted entries before the subledger check. */
    @Transactional
    public LedgerEntryRecord createAndPostInternal(JournalDraft draft, String idempotencyKey,
            UUID actorId, boolean publishPostingEvent) {
        if (actorId == null) {
            throw entryInvalid();
        }
        NormalizedDraft normalized = normalize(draft);
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = hashDraft(normalized);
        LedgerEntryRecord previous = claimOrReturn(keyHash, requestHash);
        if (previous != null) {
            return previous;
        }
        validateBalanced(normalized.lines(), normalized.policy());
        validateAccounts(normalized.lines(), true, false);
        LedgerEntryRecord entry = insertDraft(normalized, actorId, null);
        recordCreated(actorId, entry);
        postEntry(entry, normalized.lines(), actorId, publishPostingEvent);
        linkIdempotency(keyHash, entry.entryId());
        if (!publishPostingEvent) {
            // The trusted caller will create all required subledger movements before commit.
            recordPosted(actorId, entry, null);
            return load(entry.entryId());
        }
        recordPosted(actorId, entry, null);
        return load(entry.entryId());
    }

    @Transactional
    public LedgerEntryRecord reversePostedEntry(UUID originalEntryId, String reasonCode, String idempotencyKey) {
        UUID actorId = LedgerAuthorization.require("ledger:entries:reverse");
        validateCode(reasonCode, "error.ledger.entry_invalid");
        String keyHash = hashRequiredKey(idempotencyKey);
        String requestHash = digest("REVERSE|" + originalEntryId + "|" + reasonCode);
        LedgerEntryRecord previous = claimOrReturn(keyHash, requestHash);
        if (previous != null) {
            return previous;
        }
        LedgerEntryRecord original = entries.findEntry(originalEntryId, true).orElseThrow(() -> entryNotFound());
        if (original.status() != LedgerEntryStatus.POSTED || entries.findReversal(originalEntryId).isPresent()) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ENTRY_NOT_REVERSIBLE",
                    "error.ledger.entry_not_reversible");
        }
        List<LedgerLineRecord> originalLines = entries.findLines(originalEntryId);
        List<LedgerLineRecord> reversalLines = originalLines.stream().map(line -> new LedgerLineRecord(
                UUID.randomUUID(), line.lineNumber(), line.accountId(), line.currencyCode(),
                line.side() == LedgerLineSide.DEBIT ? LedgerLineSide.CREDIT : LedgerLineSide.DEBIT,
                line.amount(), "REVERSAL")).toList();
        NormalizedDraft reversalDraft = new NormalizedDraft(original.currencyCode(), "LEDGER_REVERSAL",
                originalEntryId, reasonCode, reversalLines, requirePolicy(original.currencyCode()));
        validateBalanced(reversalLines, reversalDraft.policy());
        LedgerEntryRecord reversal = insertDraft(reversalDraft, actorId, originalEntryId);
        recordCreated(actorId, reversal);
        postEntry(reversal, reversalLines, actorId);
        if (entries.markReversed(originalEntryId) != 1) {
            throw entryStateInvalid();
        }
        linkIdempotency(keyHash, reversal.entryId());
        recordPosted(actorId, reversal, originalEntryId);
        auditEvents.record(new AuditEventDraft("LEDGER.ENTRY_REVERSED", "LEDGER", AuditActorMode.USER,
                actorId, originalEntryId, "LEDGER_ENTRY", originalEntryId, reversal.entryId(),
                "POSTED", "REVERSED", AuditOutcome.SUCCESS, reasonCode, "REVERSAL_POSTED",
                original.correlationId()));
        return load(reversal.entryId());
    }

    @Transactional(readOnly = true)
    public LedgerEntryRecord findById(UUID entryId) {
        LedgerAuthorization.require("ledger:entries:read");
        return load(entryId);
    }

    private NormalizedDraft normalize(JournalDraft draft) {
        if (draft == null || draft.currencyCode() == null || !CURRENCY.matcher(draft.currencyCode()).matches()
                || !validSourceCode(draft.sourceCode()) || !validReasonCode(draft.reasonCode())) {
            throw entryInvalid();
        }
        LedgerCurrencyPolicy policy = requirePolicy(draft.currencyCode());
        List<LedgerLineRecord> lines = normalizeLines(draft.lines(), policy);
        return new NormalizedDraft(draft.currencyCode(), draft.sourceCode(), draft.sourceId(),
                draft.reasonCode(), lines, policy);
    }

    private List<LedgerLineRecord> normalizeLines(List<JournalLineDraft> requestedLines, LedgerCurrencyPolicy policy) {
        if (requestedLines == null || requestedLines.size() < 2 || requestedLines.size() > 500) {
            throw entryInvalid();
        }
        List<LedgerLineRecord> lines = new ArrayList<>();
        int number = 1;
        for (JournalLineDraft line : requestedLines) {
            if (line == null || line.accountId() == null || line.side() == null || line.amount() == null
                    || line.amount().signum() <= 0 || (line.reasonCode() != null && !validReasonCode(line.reasonCode()))) {
                throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_AMOUNT_INVALID",
                        "error.ledger.amount_invalid");
            }
            BigDecimal amount;
            try {
                amount = line.amount().setScale(policy.fractionDigits(), policy.roundingMode());
            } catch (ArithmeticException exception) {
                throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_AMOUNT_INVALID",
                        "error.ledger.amount_invalid");
            }
            if (amount.signum() <= 0 || amount.precision() > 38) {
                throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_AMOUNT_INVALID",
                        "error.ledger.amount_invalid");
            }
            lines.add(new LedgerLineRecord(UUID.randomUUID(), number++, line.accountId(),
                    policy.currencyCode(), line.side(), amount, line.reasonCode()));
        }
        return List.copyOf(lines);
    }

    private void validateBalanced(List<LedgerLineRecord> lines, LedgerCurrencyPolicy policy) {
        BigDecimal debits = BigDecimal.ZERO.setScale(policy.fractionDigits());
        BigDecimal credits = BigDecimal.ZERO.setScale(policy.fractionDigits());
        for (LedgerLineRecord line : lines) {
            if (line.side() == LedgerLineSide.DEBIT) {
                debits = debits.add(line.amount());
            } else {
                credits = credits.add(line.amount());
            }
        }
        if (lines.size() < 2 || debits.signum() <= 0 || credits.signum() <= 0 || debits.compareTo(credits) != 0) {
            throw new LedgerException(HttpStatus.UNPROCESSABLE_ENTITY, "LEDGER_ENTRY_UNBALANCED",
                    "error.ledger.entry_unbalanced");
        }
    }

    private void validateAccounts(List<LedgerLineRecord> lines, boolean requireLeaf, boolean reversal) {
        List<UUID> accountIds = lines.stream().map(LedgerLineRecord::accountId).distinct()
                .sorted(Comparator.naturalOrder()).toList();
        for (UUID accountId : accountIds) {
            LedgerAccountRecord account = accounts.findById(accountId, requireLeaf).orElseThrow(() ->
                    new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_NOT_FOUND",
                            "error.ledger.account_not_found"));
            if (!reversal && !account.active()) {
                throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_INACTIVE",
                        "error.ledger.account_inactive");
            }
            if (requireLeaf && !reversal && accounts.hasChildren(accountId)) {
                throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_ACCOUNT_NOT_POSTABLE",
                        "error.ledger.account_not_postable");
            }
        }
    }

    private void postEntry(LedgerEntryRecord entry, List<LedgerLineRecord> lines, UUID actorId) {
        postEntry(entry, lines, actorId, true);
    }

    private void postEntry(LedgerEntryRecord entry, List<LedgerLineRecord> lines, UUID actorId,
            boolean publishPostingEvent) {
        validateBalanced(lines, requirePolicy(entry.currencyCode()));
        boolean reversal = entry.reversalOfEntryId() != null;
        validateAccounts(lines, true, reversal);
        if (entries.post(entry.entryId(), actorId, java.sql.Timestamp.from(Instant.now())) != 1) {
            throw entryStateInvalid();
        }
        if (publishPostingEvent) {
            events.publishEvent(new LedgerEntryPostedEvent(entry.entryId(), entry.sourceCode(),
                    entry.sourceId(), entry.reversalOfEntryId()));
        }
    }

    private LedgerEntryRecord insertDraft(NormalizedDraft draft, UUID actorId, UUID reversalOf) {
        long sequence = entries.nextReferenceNumber();
        if (sequence < 1 || sequence > 999_999_999_999L) {
            throw entryInvalid();
        }
        Instant now = Instant.now();
        LedgerEntryRecord entry = new LedgerEntryRecord(UUID.randomUUID(),
                "LJ-%012d".formatted(sequence), LedgerEntryStatus.DRAFT, draft.currencyCode(), draft.sourceCode(),
                draft.sourceId(), safeCorrelationId(), draft.reasonCode(), actorId, now, null, null, reversalOf,
                draft.lines());
        try {
            entries.insertDraft(entry);
            entries.insertLines(entry.entryId(), entry.currencyCode(), draft.lines());
        } catch (DataIntegrityViolationException exception) {
            throw entryInvalid();
        }
        return entry;
    }

    private LedgerEntryRecord claimOrReturn(String keyHash, String requestHash) {
        entries.claimIdempotency(keyHash, requestHash);
        var claim = entries.findIdempotencyForUpdate(keyHash).orElseThrow(() ->
                new LedgerException(HttpStatus.CONFLICT, "LEDGER_IDEMPOTENCY_CONFLICT",
                        "error.ledger.idempotency_conflict"));
        if (!claim.requestHash().equals(requestHash)) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_IDEMPOTENCY_CONFLICT",
                    "error.ledger.idempotency_conflict");
        }
        return claim.entryId() == null ? null : load(claim.entryId());
    }

    private void linkIdempotency(String keyHash, UUID entryId) {
        if (entries.linkIdempotency(keyHash, entryId) != 1) {
            throw new LedgerException(HttpStatus.CONFLICT, "LEDGER_IDEMPOTENCY_CONFLICT",
                    "error.ledger.idempotency_conflict");
        }
    }

    private LedgerEntryRecord load(UUID entryId) {
        LedgerEntryRecord entry = entries.findEntry(entryId, false).orElseThrow(() -> entryNotFound());
        List<LedgerLineRecord> lines = entries.findLines(entryId);
        return new LedgerEntryRecord(entry.entryId(), entry.reference(), entry.status(), entry.currencyCode(),
                entry.sourceCode(), entry.sourceId(), entry.correlationId(), entry.reasonCode(),
                entry.createdByUserId(), entry.createdAt(), entry.postedByUserId(), entry.postedAt(),
                entry.reversalOfEntryId(), lines);
    }

    private LedgerCurrencyPolicy requirePolicy(String currencyCode) {
        return currencyPolicies.find(currencyCode).orElseThrow(() ->
                new LedgerException(HttpStatus.CONFLICT, "LEDGER_CURRENCY_POLICY_NOT_FOUND",
                        "error.ledger.currency_policy_not_found"));
    }

    private void recordCreated(UUID actorId, LedgerEntryRecord entry) {
        auditEvents.record(new AuditEventDraft("LEDGER.ENTRY_CREATED", "LEDGER", AuditActorMode.USER,
                actorId, entry.entryId(), "LEDGER_ENTRY", entry.entryId(), entry.reversalOfEntryId(),
                null, "DRAFT", AuditOutcome.SUCCESS, entry.reasonCode(), "ENTRY_CREATED",
                entry.correlationId()));
    }

    private void recordPosted(UUID actorId, LedgerEntryRecord entry, UUID reversalOf) {
        auditEvents.record(new AuditEventDraft("LEDGER.ENTRY_POSTED", "LEDGER", AuditActorMode.USER,
                actorId, entry.entryId(), "LEDGER_ENTRY", entry.entryId(), reversalOf,
                "DRAFT", "POSTED", AuditOutcome.SUCCESS, entry.reasonCode(), "ENTRY_POSTED",
                entry.correlationId()));
    }

    private String safeCorrelationId() {
        String value = MDC.get(TraceIdFilter.MDC_KEY);
        if (value == null) {
            value = UUID.randomUUID().toString();
        }
        if (value == null || value.isBlank() || value.length() > 64 || !value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw entryInvalid();
        }
        return value;
    }

    private String hashDraft(NormalizedDraft draft) {
        StringBuilder canonical = new StringBuilder("CREATE_AND_POST|")
                .append(draft.currencyCode()).append('|').append(draft.sourceCode()).append('|')
                .append(draft.sourceId()).append('|').append(draft.reasonCode());
        for (LedgerLineRecord line : draft.lines()) {
            canonical.append('|').append(line.lineNumber()).append(':').append(line.accountId()).append(':')
                    .append(line.side()).append(':').append(line.amount().toPlainString()).append(':')
                    .append(line.reasonCode() == null ? "" : line.reasonCode());
        }
        return digest(canonical.toString());
    }

    private String hashRequiredKey(String value) {
        if (value == null || !IDEMPOTENCY_KEY.matcher(value).matches()) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_IDEMPOTENCY_KEY_INVALID",
                    "error.ledger.idempotency_key_invalid");
        }
        return digest(value);
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    private boolean validCode(String value) {
        return value != null && CODE.matcher(value).matches();
    }

    private boolean validSourceCode(String value) {
        return validCode(value);
    }

    private boolean validReasonCode(String value) {
        return value != null && value.matches("[A-Z][A-Z0-9_-]{0,63}");
    }

    private void validateCode(String value, String messageKey) {
        if (!validReasonCode(value)) {
            throw new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_ENTRY_INVALID", messageKey);
        }
    }

    private LedgerException entryInvalid() {
        return new LedgerException(HttpStatus.BAD_REQUEST, "LEDGER_ENTRY_INVALID", "error.ledger.entry_invalid");
    }

    private LedgerException entryNotFound() {
        return new LedgerException(HttpStatus.NOT_FOUND, "LEDGER_ENTRY_NOT_FOUND", "error.ledger.entry_not_found");
    }

    private LedgerException entryStateInvalid() {
        return new LedgerException(HttpStatus.CONFLICT, "LEDGER_ENTRY_STATE_INVALID",
                "error.ledger.entry_state_invalid");
    }

    private record NormalizedDraft(
            String currencyCode,
            String sourceCode,
            UUID sourceId,
            String reasonCode,
            List<LedgerLineRecord> lines,
            LedgerCurrencyPolicy policy) {
    }
}
