package com.example.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.identity.authentication.IdentityUserDetailsService;
import com.example.platform.identity.persistence.IdentityPermissionRepository;
import com.example.platform.identity.persistence.IdentityRoleRepository;
import com.example.platform.identity.persistence.IdentityUserRepository;
import com.example.platform.ledger.application.CreateLedgerAccount;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerAccountService;
import com.example.platform.ledger.application.LedgerCurrencyPolicyService;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerAccountRecord;
import com.example.platform.ledger.domain.LedgerAccountType;
import com.example.platform.ledger.domain.LedgerEntryRecord;
import com.example.platform.ledger.domain.LedgerEntryStatus;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.api.error.TraceIdFilter;
import org.slf4j.MDC;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.MessageSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerAccountingIntegrationTests {

    private static final Set<String> LEDGER_AUTHORITIES = Set.of(
            "ledger:currency:policy:manage",
            "ledger:accounts:manage",
            "ledger:accounts:read",
            "ledger:entries:create",
            "ledger:entries:read",
            "ledger:entries:post",
            "ledger:entries:reverse",
            "privacy:data:access:confidential");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private LedgerAccountService accountService;
    @Autowired private LedgerCurrencyPolicyService currencyPolicyService;
    @Autowired private LedgerJournalService journalService;
    @Autowired private IdentityUserRepository users;
    @Autowired private IdentityRoleRepository roles;
    @Autowired private IdentityPermissionRepository permissions;
    @Autowired private IdentityUserDetailsService userDetails;
    @Autowired private MessageSource messageSource;

    private UUID actorId;
    private IdentityPrincipal principal;

    @BeforeEach
    void prepareLedgerActorAndCurrencyPolicy() {
        SecurityContextHolder.clearContext();
        actorId = IdentityAuthorizationTestSupport.installActor(users, roles, permissions, userDetails,
                LEDGER_AUTHORITIES);
        principal = userDetails.loadPrincipalById(actorId);
        currencyPolicyService.configure("TST", 2, RoundingMode.HALF_EVEN);
    }

    @AfterEach
    void cleanThreadAndAuditFailureTrigger() {
        jdbc.execute("DROP TRIGGER IF EXISTS ledger_test_reject_audit ON audit_events");
        jdbc.execute("DROP FUNCTION IF EXISTS ledger_test_reject_audit_fn()");
        jdbc.execute("DROP TRIGGER IF EXISTS ledger_test_reject_second_line ON ledger_journal_lines");
        jdbc.execute("DROP FUNCTION IF EXISTS ledger_test_reject_second_line_fn()");
        SecurityContextHolder.clearContext();
    }

    @Test
    void supportsBilingualAccountsAndPreventsPostingToParentAccounts() {
        LedgerAccountRecord parent = account("AST_PARENT", LedgerAccountType.ASSET, null);
        LedgerAccountRecord child = account("AST_CHILD", LedgerAccountType.ASSET, parent.accountId());
        LedgerAccountRecord offset = account("EQ_OFFSET", LedgerAccountType.EQUITY, null);
        assertEquals("حساب أصل", parent.nameAr());
        assertEquals("Asset account", parent.nameEn());
        assertEquals(parent.accountId(), child.parentAccountId());

        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "MANUAL_ADJUSTMENT", UUID.randomUUID(),
                "OPENING_TEST", line(parent.accountId(), LedgerLineSide.DEBIT, "10.00"),
                line(offset.accountId(), LedgerLineSide.CREDIT, "10.00")));
        LedgerException exception = assertThrows(LedgerException.class,
                () -> journalService.postDraft(draft.entryId(), idempotencyKey("post-parent")));
        assertEquals("LEDGER_ACCOUNT_NOT_POSTABLE", exception.errorCode());
        assertEquals(LedgerEntryStatus.DRAFT, journalService.findById(draft.entryId()).status());
    }

    @Test
    void appliesConfiguredRoundingAndRejectsUnbalancedAmounts() {
        LedgerAccountRecord debit = account("AST_DEBIT", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("REV_CREDIT", LedgerAccountType.REVENUE, null);
        JournalDraft rounded = draft("TST", "BILLING_TEST", UUID.randomUUID(), "ROUNDING_TEST",
                line(debit.accountId(), LedgerLineSide.DEBIT, "10.004"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "10.00"));
        LedgerEntryRecord posted = journalService.createAndPost(rounded, idempotencyKey("rounding-case"));
        assertEquals(LedgerEntryStatus.POSTED, posted.status());
        assertEquals(new BigDecimal("10.00"), posted.lines().getFirst().amount());

        JournalDraft unbalanced = draft("TST", "BILLING_TEST", UUID.randomUUID(), "ROUNDING_FAIL",
                line(debit.accountId(), LedgerLineSide.DEBIT, "10.006"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "10.00"));
        LedgerException exception = assertThrows(LedgerException.class,
                () -> journalService.createAndPost(unbalanced, idempotencyKey("rounding-fail")));
        assertEquals("LEDGER_ENTRY_UNBALANCED", exception.errorCode());
    }

    @Test
    void rejectsUnconfiguredCurrenciesAndInvalidAmountsBeforePersistence() {
        LedgerAccountRecord debit = account("AST_INVALID_AMOUNT", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_INVALID_AMOUNT", LedgerAccountType.LIABILITY, null);
        UUID unsupportedSource = UUID.randomUUID();
        LedgerException unsupported = assertThrows(LedgerException.class, () -> journalService.createAndPost(
                draft("ZZQ", "INVALID_TEST", unsupportedSource, "UNSUPPORTED_CURRENCY",
                        line(debit.accountId(), LedgerLineSide.DEBIT, "1.00"),
                        line(credit.accountId(), LedgerLineSide.CREDIT, "1.00")), idempotencyKey("unsupported")));
        assertEquals("LEDGER_CURRENCY_POLICY_NOT_FOUND", unsupported.errorCode());

        List<BigDecimal> invalidAmounts = List.of(BigDecimal.ZERO, new BigDecimal("-1"),
                new BigDecimal("0.001"), new BigDecimal("123456789012345678901234567890123456789"));
        for (BigDecimal amount : invalidAmounts) {
            UUID sourceId = UUID.randomUUID();
            JournalDraft invalid = draft("TST", "INVALID_TEST", sourceId, "INVALID_AMOUNT",
                    new JournalLineDraft(debit.accountId(), LedgerLineSide.DEBIT, amount, null),
                    line(credit.accountId(), LedgerLineSide.CREDIT, "1.00"));
            LedgerException exception = assertThrows(LedgerException.class,
                    () -> journalService.createAndPost(invalid, idempotencyKey("invalid-amount")));
            assertEquals("LEDGER_AMOUNT_INVALID", exception.errorCode());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                    Integer.class, sourceId));
        }
    }

    @Test
    void sameIdempotencyKeyReturnsSameEntryAndDifferentPayloadConflicts() {
        LedgerAccountRecord debit = account("AST_IDEMP", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_IDEMP", LedgerAccountType.LIABILITY, null);
        UUID sourceId = UUID.randomUUID();
        JournalDraft first = draft("TST", "INTERNAL_TEST", sourceId, "IDEMPOTENT_POST",
                line(debit.accountId(), LedgerLineSide.DEBIT, "25.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "25.00"));

        String key = idempotencyKey("idem-key");
        LedgerEntryRecord initial = journalService.createAndPost(first, key);
        LedgerEntryRecord retry = journalService.createAndPost(first, key);
        assertEquals(initial.entryId(), retry.entryId());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                Integer.class, sourceId));

        JournalDraft changed = draft("TST", "INTERNAL_TEST", sourceId, "IDEMPOTENT_POST_CHANGED",
                line(debit.accountId(), LedgerLineSide.DEBIT, "26.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "26.00"));
        LedgerException conflict = assertThrows(LedgerException.class,
                () -> journalService.createAndPost(changed, key));
        assertEquals("LEDGER_IDEMPOTENCY_CONFLICT", conflict.errorCode());
    }

    @Test
    void postingAnExistingDraftIsIdempotentForTheSameKey() {
        LedgerAccountRecord debit = account("AST_POST_IDEMP", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_POST_IDEMP", LedgerAccountType.LIABILITY, null);
        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "POST_DRAFT_IDEMP", UUID.randomUUID(),
                "POST_DRAFT_IDEMPOTENCY", line(debit.accountId(), LedgerLineSide.DEBIT, "9.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "9.00")));
        String key = idempotencyKey("post-draft");

        LedgerEntryRecord posted = journalService.postDraft(draft.entryId(), key);
        LedgerEntryRecord retry = journalService.postDraft(draft.entryId(), key);
        assertEquals(posted.entryId(), retry.entryId());
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events
                WHERE subject_id = ? AND event_type = 'LEDGER.ENTRY_POSTED'
                """, Integer.class, draft.entryId()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_idempotency_requests WHERE entry_id = ?
                """, Integer.class, draft.entryId()));
    }

    @Test
    void postedEntriesAreImmutableAndReversalIsLinkedAndIdempotent() {
        LedgerAccountRecord debit = account("AST_REVERSAL", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_REVERSAL", LedgerAccountType.EQUITY, null);
        String originalKey = idempotencyKey("original-post");
        LedgerEntryRecord original = journalService.createAndPost(draft("TST", "INTERNAL_TEST",
                UUID.randomUUID(), "REVERSAL_TEST",
                line(debit.accountId(), LedgerLineSide.DEBIT, "40.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "40.00")), originalKey);
        assertEquals(0, accountNetBalance(debit.accountId()).compareTo(new BigDecimal("40.00")));
        assertEquals(0, accountNetBalance(credit.accountId()).compareTo(new BigDecimal("-40.00")));

        accountService.deactivate(debit.accountId());
        String reversalKey = idempotencyKey("reverse-key");
        LedgerEntryRecord reversal = journalService.reversePostedEntry(
                original.entryId(), "REVERSAL_REASON", reversalKey);
        assertEquals(LedgerEntryStatus.POSTED, reversal.status());
        assertEquals(original.entryId(), reversal.reversalOfEntryId());
        assertEquals(LedgerEntryStatus.REVERSED, journalService.findById(original.entryId()).status());
        assertEquals(LedgerLineSide.CREDIT, reversal.lines().getFirst().side());
        assertEquals(new BigDecimal("40.00"), reversal.lines().getFirst().amount());
        assertEquals(0, accountNetBalance(debit.accountId()).compareTo(BigDecimal.ZERO));
        assertEquals(0, accountNetBalance(credit.accountId()).compareTo(BigDecimal.ZERO));
        assertEquals(reversal.entryId(), journalService.reversePostedEntry(
                original.entryId(), "REVERSAL_REASON", reversalKey).entryId());
        assertThrows(LedgerException.class, () -> journalService.reversePostedEntry(
                original.entryId(), "REVERSAL_REASON", idempotencyKey("reverse-other")));
        String auditJson = jdbc.queryForObject("""
                SELECT COALESCE(string_agg(to_jsonb(event)::text, ' '), '')
                FROM audit_events event WHERE event.subject_id IN (?, ?)
                """, String.class, original.entryId(), reversal.entryId());
        assertFalse(auditJson.contains("40.00"));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events
                WHERE subject_id = ? AND event_type = 'LEDGER.ENTRY_REVERSED'
                """, Integer.class, original.entryId()));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "DELETE FROM ledger_journal_lines WHERE entry_id = ?", original.entryId()));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "UPDATE ledger_journal_entries SET reason_code='ALTERED' WHERE entry_id=?", original.entryId()));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "DELETE FROM ledger_journal_entries WHERE entry_id = ?", original.entryId()));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "UPDATE ledger_journal_entries SET reason_code='ALTERED' WHERE entry_id=?", reversal.entryId()));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "DELETE FROM ledger_journal_lines WHERE entry_id = ?", reversal.entryId()));
    }

    @Test
    void concurrentIdenticalRequestsCreateExactlyOnePostedEntry() throws Exception {
        LedgerAccountRecord debit = account("AST_RACE", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_RACE", LedgerAccountType.LIABILITY, null);
        UUID sourceId = UUID.randomUUID();
        JournalDraft command = draft("TST", "CONCURRENT_TEST", sourceId, "CONCURRENT_POST",
                line(debit.accountId(), LedgerLineSide.DEBIT, "75.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "75.00"));
        String key = idempotencyKey("concurrent-key");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<LedgerEntryRecord> work = asActor(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent ledger test did not start");
                }
                return journalService.createAndPost(command, key);
            });
            Future<LedgerEntryRecord> first = executor.submit(work);
            Future<LedgerEntryRecord> second = executor.submit(work);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            LedgerEntryRecord firstResult = first.get(25, TimeUnit.SECONDS);
            LedgerEntryRecord secondResult = second.get(25, TimeUnit.SECONDS);
            assertEquals(firstResult.entryId(), secondResult.entryId());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                    Integer.class, sourceId));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM audit_events WHERE subject_id = ?
                        AND event_type = 'LEDGER.ENTRY_POSTED'
                    """, Integer.class, firstResult.entryId()));
            assertEquals(0, accountNetBalance(debit.accountId()).compareTo(new BigDecimal("75.00")));
            assertEquals(0, accountNetBalance(credit.accountId()).compareTo(new BigDecimal("-75.00")));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentAttemptsToPostOneDraftHaveExactlyOneWinner() throws Exception {
        LedgerAccountRecord debit = account("AST_POST_RACE", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_POST_RACE", LedgerAccountType.LIABILITY, null);
        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "POST_RACE_TEST", UUID.randomUUID(),
                "POST_RACE", line(debit.accountId(), LedgerLineSide.DEBIT, "12.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "12.00")));
        String firstKey = idempotencyKey("post-race-one");
        String secondKey = idempotencyKey("post-race-two");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<String> attemptOne = asActor(() -> racePost(draft.entryId(), firstKey, ready, start));
            Callable<String> attemptTwo = asActor(() -> racePost(draft.entryId(), secondKey, ready, start));
            Future<String> first = executor.submit(attemptOne);
            Future<String> second = executor.submit(attemptTwo);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<String> results = List.of(first.get(25, TimeUnit.SECONDS), second.get(25, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(result -> result.startsWith("POSTED:")).count());
            assertEquals(1, results.stream().filter("LEDGER_ENTRY_STATE_INVALID"::equals).count());
            assertEquals(LedgerEntryStatus.POSTED, journalService.findById(draft.entryId()).status());
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM audit_events WHERE subject_id = ?
                        AND event_type = 'LEDGER.ENTRY_POSTED'
                    """, Integer.class, draft.entryId()));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentReversalsOfOneEntryProduceExactlyOneReversal() throws Exception {
        LedgerAccountRecord debit = account("AST_REVERSE_RACE", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_REVERSE_RACE", LedgerAccountType.EQUITY, null);
        LedgerEntryRecord original = journalService.createAndPost(draft("TST", "REVERSAL_RACE", UUID.randomUUID(),
                "REVERSAL_RACE", line(debit.accountId(), LedgerLineSide.DEBIT, "11.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "11.00")), idempotencyKey("reverse-race-post"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<String> firstCall = asActor(() -> raceReverse(original.entryId(),
                    idempotencyKey("reverse-race-one"), ready, start));
            Callable<String> secondCall = asActor(() -> raceReverse(original.entryId(),
                    idempotencyKey("reverse-race-two"), ready, start));
            Future<String> first = executor.submit(firstCall);
            Future<String> second = executor.submit(secondCall);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            List<String> outcomes = List.of(first.get(25, TimeUnit.SECONDS), second.get(25, TimeUnit.SECONDS));
            assertEquals(1, outcomes.stream().filter(value -> value.startsWith("REVERSED:")).count());
            assertEquals(1, outcomes.stream().filter("LEDGER_ENTRY_NOT_REVERSIBLE"::equals).count());
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM ledger_journal_entries WHERE reversal_of_entry_id = ?
                    """, Integer.class, original.entryId()));
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM audit_events
                    WHERE subject_id = ? AND event_type = 'LEDGER.ENTRY_REVERSED'
                    """, Integer.class, original.entryId()));
            assertEquals(0, accountNetBalance(debit.accountId()).compareTo(BigDecimal.ZERO));
            assertEquals(0, accountNetBalance(credit.accountId()).compareTo(BigDecimal.ZERO));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void keepsCurrencyLedgersSeparateAndRejectsCrossCurrencyLines() {
        currencyPolicyService.configure("OTH", 0, RoundingMode.HALF_UP);
        LedgerAccountRecord debit = account("AST_CURRENCY", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("REV_CURRENCY", LedgerAccountType.REVENUE, null);
        LedgerEntryRecord twoDecimal = journalService.createAndPost(draft("TST", "CURRENCY_TEST",
                UUID.randomUUID(), "CURRENCY_TST", line(debit.accountId(), LedgerLineSide.DEBIT, "5.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "5.00")), idempotencyKey("currency-tst"));
        LedgerEntryRecord zeroDecimal = journalService.createAndPost(draft("OTH", "CURRENCY_TEST",
                UUID.randomUUID(), "CURRENCY_OTH", line(debit.accountId(), LedgerLineSide.DEBIT, "5"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "5")), idempotencyKey("currency-oth"));
        assertEquals("TST", twoDecimal.currencyCode());
        assertEquals("OTH", zeroDecimal.currencyCode());

        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "CURRENCY_TEST",
                UUID.randomUUID(), "CURRENCY_MIX_REJECTED",
                line(debit.accountId(), LedgerLineSide.DEBIT, "3.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "3.00")));
        assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO ledger_journal_lines(line_id, entry_id, line_number, account_id,
                    currency_code, side, amount, reason_code)
                VALUES (?, ?, 3, ?, 'OTH', 'DEBIT', 1, NULL)
                """, UUID.randomUUID(), draft.entryId(), debit.accountId()));
    }

    @Test
    void usesOneCorrelationIdForTheEntryAndItsAuditEventsAndLocalizesErrors() {
        LedgerAccountRecord debit = account("AST_TRACE", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_TRACE", LedgerAccountType.EQUITY, null);
        String correlationId = "ledger-" + UUID.randomUUID().toString().replace("-", "");
        MDC.put(TraceIdFilter.MDC_KEY, correlationId);
        try {
            LedgerEntryRecord entry = journalService.createAndPost(draft("TST", "TRACE_TEST", UUID.randomUUID(),
                    "TRACE_CORRELATION", line(debit.accountId(), LedgerLineSide.DEBIT, "7.00"),
                    line(credit.accountId(), LedgerLineSide.CREDIT, "7.00")), idempotencyKey("trace-key"));
            assertEquals(correlationId, entry.correlationId());
            assertEquals(2, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM audit_events WHERE subject_id = ? AND correlation_id = ?
                        AND event_type IN ('LEDGER.ENTRY_CREATED', 'LEDGER.ENTRY_POSTED')
                    """, Integer.class, entry.entryId(), correlationId));
        } finally {
            MDC.remove(TraceIdFilter.MDC_KEY);
        }
        assertTrue(messageSource.getMessage("error.ledger.entry_unbalanced", null, Locale.ENGLISH)
                .contains("Debits"));
        assertTrue(messageSource.getMessage("error.ledger.entry_unbalanced", null, Locale.forLanguageTag("ar"))
                .contains("المدين"));
    }

    @Test
    void databaseBalanceConstraintRollsBackDirectUnbalancedPosting() {
        LedgerAccountRecord debit = account("AST_DB_GUARD", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("REV_DB_GUARD", LedgerAccountType.REVENUE, null);
        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "DB_GUARD_TEST", UUID.randomUUID(),
                "DB_BALANCE_GUARD", line(debit.accountId(), LedgerLineSide.DEBIT, "18.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "17.00")));

        assertThrows(DataAccessException.class, () -> jdbc.update("""
                UPDATE ledger_journal_entries SET status='POSTED', posted_by_user_id=?, posted_at=?
                WHERE entry_id=?
                """, actorId, Timestamp.from(Instant.now()), draft.entryId()));
        assertEquals(LedgerEntryStatus.DRAFT, journalService.findById(draft.entryId()).status());
    }

    @Test
    void postgresRejectsNanAndInfiniteAmountsAtTheDatabaseBoundary() {
        LedgerAccountRecord debit = account("AST_NONFINITE", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_NONFINITE", LedgerAccountType.EQUITY, null);
        LedgerEntryRecord draft = journalService.createDraft(draft("TST", "NONFINITE_TEST", UUID.randomUUID(),
                "NONFINITE_GUARD", line(debit.accountId(), LedgerLineSide.DEBIT, "2.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "2.00")));

        for (String nonFinite : List.of("NaN", "Infinity", "-Infinity")) {
            assertThrows(DataAccessException.class, () -> jdbc.update("""
                    INSERT INTO ledger_journal_lines(line_id, entry_id, line_number, account_id,
                        currency_code, side, amount, reason_code)
                    VALUES (?, ?, 3, ?, 'TST', 'DEBIT', CAST(? AS NUMERIC), NULL)
                    """, UUID.randomUUID(), draft.entryId(), debit.accountId(), nonFinite));
        }
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_journal_lines WHERE entry_id = ?", Integer.class, draft.entryId()));
        assertEquals(LedgerEntryStatus.DRAFT, journalService.findById(draft.entryId()).status());
    }

    @Test
    void everyPostedJournalEntryIsBalancedAndWithinConfiguredCurrencyPrecision() {
        Integer invalidEntries = jdbc.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT entry.entry_id
                    FROM ledger_journal_entries entry
                    LEFT JOIN ledger_currency_policies policy ON policy.currency_code = entry.currency_code
                    LEFT JOIN ledger_journal_lines line ON line.entry_id = entry.entry_id
                    WHERE entry.status IN ('POSTED', 'REVERSED')
                    GROUP BY entry.entry_id, policy.fraction_digits
                    HAVING policy.fraction_digits IS NULL
                        OR COUNT(line.line_id) < 2
                        OR COALESCE(SUM(line.amount) FILTER (WHERE line.side = 'DEBIT'), 0) <= 0
                        OR COALESCE(SUM(line.amount) FILTER (WHERE line.side = 'CREDIT'), 0) <= 0
                        OR COALESCE(SUM(line.amount) FILTER (WHERE line.side = 'DEBIT'), 0)
                            <> COALESCE(SUM(line.amount) FILTER (WHERE line.side = 'CREDIT'), 0)
                        OR BOOL_OR(line.amount >= 1000000000000000000000000000000::NUMERIC
                            OR line.amount <> round(line.amount, policy.fraction_digits))
                ) invalid
                """, Integer.class);
        assertEquals(0, invalidEntries);
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN ('ledger_account_balances', 'ledger_balance_cache')
                """, Integer.class));
    }

    @Test
    void databaseFailureAfterFirstLineRollsBackTheDraftAndInsertedLine() {
        LedgerAccountRecord debit = account("AST_MID_FAIL", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_MID_FAIL", LedgerAccountType.EQUITY, null);
        UUID sourceId = UUID.randomUUID();
        installSecondLineFailureTrigger();

        assertThrows(DataAccessException.class, () -> journalService.createDraft(draft("TST", "MID_FAIL_TEST",
                sourceId, "MID_INSERT_FAILURE", line(debit.accountId(), LedgerLineSide.DEBIT, "6.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "6.00"))));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                Integer.class, sourceId));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ledger_journal_lines line
                JOIN ledger_journal_entries entry ON entry.entry_id = line.entry_id
                WHERE entry.source_id = ?
                """, Integer.class, sourceId));
    }

    @Test
    void auditFailureRollsBackEntryAndIdempotencyClaim() {
        LedgerAccountRecord debit = account("AST_AUDIT_FAIL", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("EQ_AUDIT_FAIL", LedgerAccountType.EQUITY, null);
        UUID sourceId = UUID.randomUUID();
        JournalDraft command = draft("TST", "AUDIT_FAILURE_TEST", sourceId, "AUDIT_ROLLBACK",
                line(debit.accountId(), LedgerLineSide.DEBIT, "5.00"),
                line(credit.accountId(), LedgerLineSide.CREDIT, "5.00"));
        installAuditFailureTrigger();
        String key = idempotencyKey("audit-failure");

        assertThrows(RuntimeException.class,
                () -> journalService.createAndPost(command, key));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                Integer.class, sourceId));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_idempotency_requests WHERE entry_id IS NULL", Integer.class));
        jdbc.execute("DROP TRIGGER ledger_test_reject_audit ON audit_events");
        jdbc.execute("DROP FUNCTION ledger_test_reject_audit_fn()");
        LedgerEntryRecord recovered = journalService.createAndPost(command, key);
        assertEquals(LedgerEntryStatus.POSTED, recovered.status());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                Integer.class, sourceId));
    }

    @Test
    void ledgerHasNoPublicPostingEndpointAndRequestRequiresInternalServiceAuthority() throws Exception {
        mockMvc.perform(post("/api/ledger/entries").with(authentication(authenticationForActor())).with(csrf())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());

        LedgerAccountRecord debit = account("AST_DENIED", LedgerAccountType.ASSET, null);
        LedgerAccountRecord credit = account("LIAB_DENIED", LedgerAccountType.LIABILITY, null);
        SecurityContextHolder.clearContext();
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> journalService.createDraft(draft("TST", "DENIED_TEST", UUID.randomUUID(), "DENIED",
                        line(debit.accountId(), LedgerLineSide.DEBIT, "1.00"),
                        line(credit.accountId(), LedgerLineSide.CREDIT, "1.00"))));
        UUID deniedSourceId = UUID.randomUUID();
        SecurityContextHolder.setContext(contextForActor());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ledger:entries:create"))));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> journalService.createAndPost(draft("TST", "DENIED_TEST", deniedSourceId,
                        "MISSING_POST_PERMISSION", line(debit.accountId(), LedgerLineSide.DEBIT, "1.00"),
                        line(credit.accountId(), LedgerLineSide.CREDIT, "1.00")), idempotencyKey("denied-post")));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ledger_journal_entries WHERE source_id = ?",
                Integer.class, deniedSourceId));
        SecurityContextHolder.setContext(contextForActor());
    }

    private LedgerAccountRecord account(String suffix, LedgerAccountType type, UUID parentId) {
        return accountWithoutSecurity(uniqueCode(suffix), type, parentId);
    }

    private LedgerAccountRecord accountWithoutSecurity(String code, LedgerAccountType type, UUID parentId) {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            SecurityContextHolder.setContext(contextForActor());
        }
        return accountService.create(new CreateLedgerAccount(code, type, parentId,
                "Asset account", "حساب أصل"));
    }

    private String idempotencyKey(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    private String uniqueCode(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private JournalDraft draft(String currency, String source, UUID sourceId, String reason,
            JournalLineDraft... lines) {
        return new JournalDraft(currency, source, sourceId, reason, List.of(lines));
    }

    private JournalLineDraft line(UUID accountId, LedgerLineSide side, String amount) {
        return new JournalLineDraft(accountId, side, new BigDecimal(amount), null);
    }

    private Authentication authenticationForActor() {
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private SecurityContext contextForActor() {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authenticationForActor());
        return context;
    }

    private <T> Callable<T> asActor(Callable<T> task) {
        return () -> {
            SecurityContextHolder.setContext(contextForActor());
            try {
                return task.call();
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private BigDecimal accountNetBalance(UUID accountId) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN line.side = 'DEBIT' THEN line.amount ELSE -line.amount END), 0)
                FROM ledger_journal_lines line
                JOIN ledger_journal_entries entry ON entry.entry_id = line.entry_id
                WHERE line.account_id = ? AND entry.status IN ('POSTED', 'REVERSED')
                """, BigDecimal.class, accountId);
    }

    private String raceReverse(UUID originalEntryId, String idempotencyKey,
            CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent reversal test did not start");
        }
        try {
            LedgerEntryRecord reversal = journalService.reversePostedEntry(
                    originalEntryId, "CONCURRENT_REVERSAL", idempotencyKey);
            return "REVERSED:" + reversal.entryId();
        } catch (LedgerException exception) {
            return exception.errorCode();
        }
    }

    private String racePost(UUID entryId, String idempotencyKey, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent ledger test did not start");
        }
        try {
            LedgerEntryRecord posted = journalService.postDraft(entryId, idempotencyKey);
            return "POSTED:" + posted.entryId();
        } catch (LedgerException exception) {
            return exception.errorCode();
        }
    }

    private void installSecondLineFailureTrigger() {
        jdbc.execute("""
                CREATE FUNCTION ledger_test_reject_second_line_fn() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.line_number = 2 THEN
                        RAISE EXCEPTION 'forced second line failure' USING ERRCODE = 'P0001';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER ledger_test_reject_second_line BEFORE INSERT ON ledger_journal_lines
                FOR EACH ROW EXECUTE FUNCTION ledger_test_reject_second_line_fn()
                """);
    }

    private void installAuditFailureTrigger() {
        jdbc.execute("""
                CREATE FUNCTION ledger_test_reject_audit_fn() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type = 'LEDGER.ENTRY_POSTED' THEN
                        RAISE EXCEPTION 'forced ledger audit failure' USING ERRCODE = 'P0001';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """);
        jdbc.execute("""
                CREATE TRIGGER ledger_test_reject_audit BEFORE INSERT ON audit_events
                FOR EACH ROW EXECUTE FUNCTION ledger_test_reject_audit_fn()
                """);
    }
}
