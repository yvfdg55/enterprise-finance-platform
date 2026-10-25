# Financial Reconciliation Review

**Project:** Enterprise Finance Platform
**Task:** Prompt 006 — Ledger and Subsidiary Ledger Reconciliation
**Date:** 2026-10-24
**Database:** isolated PostgreSQL `localhost:5433/platform_test` only
**PostgreSQL:** 16.15
**Production access:** none
**Historical migrations:** V1–V18 unchanged
**Domestic transfers/payments:** not implemented

## 1. Executive conclusion

The reviewed posting, customer-account subsidiary-ledger, balance/reservation, transaction-engine, reversal, and audit paths provide direct evidence for the required invariants on the supported local paths. PostgreSQL triggers and the application listeners jointly enforce the account, mapping, side, amount, currency, posting-status, reversal-linkage, and reservation-capture constraints.

No confirmed production defect was found in this scope. The only change made for this task was additional PostgreSQL-backed integration assertions that explicitly check all important GL/subsidiary-ledger linkage fields for both a normal customer-account posting and its reversal. No production source, schema, accounting rule, migration, API, or financial behavior was changed.

The evidence is still not sufficient to claim production readiness, regulatory compliance, settlement correctness, or authorization for domestic transfers. Several broader reconciliation and failure-injection capabilities remain partial or unverified and require explicit policy/operational decisions.

**Decision:** reconciliation remediation is accepted for the covered local paths; domestic-transfer implementation remains unauthorized by this review.

## 2. Git preservation and repository state

### Before the task

The repository was inspected before any change:

```text
## main...origin/main
 M src/main/java/com/example/platform/config/LocaleConfiguration.java
 M src/test/java/com/example/platform/ApiErrorHandlingIntegrationTests.java
 M src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java
 M src/test/java/com/example/platform/LocalizationIntegrationTests.java
?? BILINGUAL_LOCALIZATION_REPORT.md
?? FINANCIAL_CORE_INTEGRITY_REVIEW.md
?? FINANCIAL_CORE_REMEDIATION_REPORT.md
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

```text
HEAD: 755ce3221b252b73dc6f2f06ae03a346bb83d90b
755ce32 2026-10-24T02:22:04+00:00 docs: add project status and roadmap audit
```

All of these pre-existing modifications and untracked files were preserved. The Arabic/English localization foundation was confirmed in `BILINGUAL_LOCALIZATION_REPORT.md` and remains unchanged by this task.

### After the task

The task added only:

```text
 M src/test/java/com/example/platform/CustomerAccountIntegrationTests.java
?? FINANCIAL_RECONCILIATION_REVIEW.md
```

The earlier localization, transaction-engine, V18, and report changes remain present and were not rewritten or deleted.

## 3. Evidence reviewed

### General ledger

- `src/main/java/com/example/platform/ledger/application/LedgerJournalService.java`
- `src/main/java/com/example/platform/ledger/application/LedgerAccountPostingQueryService.java`
- `src/main/java/com/example/platform/ledger/persistence/LedgerJournalRepository.java`
- `src/main/resources/db/migration/V13__create_ledger_accounting_core.sql`
- `src/test/java/com/example/platform/LedgerAccountingIntegrationTests.java`

### Customer-account subsidiary ledger

- `src/main/java/com/example/platform/accounts/application/CustomerAccountLedgerPostingListener.java`
- `src/main/java/com/example/platform/accounts/persistence/CustomerAccountRepository.java`
- `src/main/resources/db/migration/V15__create_customer_accounts_module.sql`
- `src/test/java/com/example/platform/CustomerAccountIntegrationTests.java`

### Balances and reservations

- `src/main/java/com/example/platform/balance/application/CustomerAccountBalanceService.java`
- `src/main/java/com/example/platform/balance/persistence/CustomerAccountBalanceRepository.java`
- `src/main/resources/db/migration/V16__create_account_balance_reservations.sql`
- `src/test/java/com/example/platform/CustomerAccountBalanceIntegrationTests.java`

### Transaction engine and audit

- `src/main/java/com/example/platform/transactionengine/application/FinancialOperationService.java`
- `src/main/java/com/example/platform/transactionengine/persistence/FinancialOperationRepository.java`
- `src/main/resources/db/migration/V17__create_transaction_engine.sql`
- `src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql`
- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
- `src/main/java/com/example/platform/audit/application/AuditEventService.java`
- `src/test/java/com/example/platform/AuditEventIntegrationTests.java`

Previous findings were also read from:

- `FINANCIAL_CORE_INTEGRITY_REVIEW.md`
- `FINANCIAL_CORE_REMEDIATION_REPORT.md`
- `BILINGUAL_LOCALIZATION_REPORT.md`

## 4. Findings by capability

### 4.1 GL balancing, precision, and currency separation — VERIFIED

**Evidence:** `LedgerJournalService`, V13 ledger guards, and `LedgerAccountingIntegrationTests`.

The service normalizes amounts according to the configured currency policy, requires positive amounts and at least two lines, validates equal debit/credit totals, rejects unconfigured currencies and invalid precision, and validates active leaf accounts. PostgreSQL independently enforces draft-only line changes, currency-policy precision, posted-entry balance, and posted-entry immutability.

The tests cover configured rounding, unbalanced journals, invalid amounts, unconfigured currencies, currency separation, direct database boundary rejection, duplicate requests, and concurrent posting.

**Residual gap:** no high-volume or property-based corpus over arbitrary historical journals, and no independent reconciliation job/report exists.

**Severity:** low for covered posting paths; medium if a future path bypasses the service and the existing guards.

**Acceptance criterion:** every committed posted/reversed entry in a generated multi-line corpus has equal debit and credit totals at the configured currency scale, while invalid journals commit no partial entry or lines.

### 4.2 Customer-account posting to GL mapping — VERIFIED for supported paths

**Evidence:** `CustomerAccountLedgerPostingListener`, V15 `customer_account_ledger_movement_guard`, `LedgerAccountPostingQueryService`, and the new assertions in `CustomerAccountIntegrationTests`.

The BEFORE_COMMIT listener requires:

- a non-null customer account source;
- an active account;
- a posted, non-reversal `CUSTOMER_ACCOUNT` entry;
- the account's configured control ledger account;
- the account base currency;
- exactly one matching control-account line; and
- a positive amount.

The database guard independently checks the account, entry status, entry currency, movement currency, exactly one control-account line, side, amount, source code, source account ID, and absence of an inappropriate reversal link. Movement rows are append-only and the `ledger_entry_id` is unique.

The new test assertion validates, using PostgreSQL joins, that the persisted subsidiary movement and GL line agree on:

- customer account and control-account mapping;
- source code and source ID;
- posted status;
- currency;
- debit/credit side; and
- amount.

**Status:** VERIFIED for the application and database posting paths covered by the suite.

**Residual gap:** there is no standalone reconciliation command/report that scans arbitrary historical data and reports divergence without attempting repair.

**Severity:** high if a future bypass can write inconsistent rows; current tested paths are guarded.

### 4.3 Reversal linkage and direction — VERIFIED for supported paths

**Evidence:** `LedgerJournalService.reversePostedEntry`, V13 reversal guards, V15 reversal movement guard, `CustomerAccountLedgerPostingListener.linkCustomerAccountReversal`, existing account/ledger tests, and the new reversal assertion.

The reversal service locks and validates the original posted entry, creates exact inverse lines, posts the reversal, marks the original `REVERSED`, and prevents a second reversal. The customer-account reversal listener requires the original subsidiary movement and verifies:

- same account;
- same currency;
- equal amount;
- opposite side;
- `LEDGER_REVERSAL` source;
- `source_id` equal to the original ledger entry;
- `reversal_of_entry_id` equal to the original ledger entry; and
- no closed account.

The new PostgreSQL assertion confirms the persisted reversal movement is linked to the original movement and that the reversal GL line matches amount/currency and has the opposite side.

**Status:** VERIFIED for tested customer-account reversal paths.

**Residual gap:** reversals for non-customer ledger entries intentionally have no customer-account movement. That policy is implemented but should remain explicit for future products.

### 4.4 Failed and rolled-back operations — VERIFIED for covered local paths

**Evidence:** `FinancialOperationService`, transaction-engine tests, balance capture tests, V13/V15/V16 guards, and `FINANCIAL_CORE_REMEDIATION_REPORT.md`.

Financial operation work runs in a `REQUIRES_NEW` transaction. The existing adversarial test performs reservation creation, customer-account posting, capture, and then deterministic failure. It verifies rollback of the GL entry, subsidiary movement, reservation capture, completion state, and completion audit while retaining the sanitized FAILED operation/audit record in the separate failure transaction.

The pending-account posting test also verifies no ledger entry and no subsidiary movement is left when account activation prerequisites fail.

**Status:** VERIFIED for the tested transaction boundaries.

**Residual gap:** no process crash/restart simulation or database-session failure test exists between each individual commit boundary.

**Severity:** high operational risk if future asynchronous/external orchestration is added without equivalent recovery controls.

### 4.5 Duplicate and concurrent posting — VERIFIED for covered paths; broader load evidence PARTIAL

**Evidence:** `LedgerAccountingIntegrationTests`, `CustomerAccountBalanceIntegrationTests`, and `FinancialOperationEngineIntegrationTests`.

Covered behavior includes:

- repeated identical GL idempotency requests;
- changed-payload idempotency conflicts;
- concurrent identical journal requests;
- concurrent attempts to post one draft;
- concurrent reversals;
- concurrent reservations against one account balance;
- competing funded transaction-engine operations;
- concurrent execution of one financial operation; and
- concurrent recovery initiation with at-most-one linked recovery.

PostgreSQL row locks, unique idempotency constraints, status predicates, and partial unique recovery indexing protect the supported two-contender cases.

**Status:** VERIFIED for the covered two-contender and same-key scenarios; PARTIAL for stress/load and crash/restart behavior.

**Acceptance criterion for remaining evidence:** at least 20 concurrent identical/conflicting requests under an isolated test harness produce one deterministic financial result per key and no orphan idempotency, movement, reservation, or audit row after an injected session failure.

### 4.6 Reservation capture consistency — VERIFIED for covered paths

**Evidence:** `CustomerAccountBalanceService`, V16 capture guard, `FinancialOperationRepository.isMatchingReservation`, `CustomerAccountBalanceIntegrationTests`, and `FinancialOperationEngineIntegrationTests`.

Capture is accepted only for an active, non-expired reservation and an already posted exact customer-account debit with:

- matching account;
- matching currency;
- matching amount;
- exactly one control-account line;
- debit side;
- `CUSTOMER_ACCOUNT` source;
- no reversal link; and
- `capture_ledger_entry_id` set to that entry.

The reservation and journal operations run in the same outer transaction for transaction-engine work. Tests cover a wrong-amount rejection, successful exact capture, idempotent capture replay, rollback, and operation-level capture/posting assertions.

**Status:** VERIFIED for covered local paths.

**Residual gap:** exact clock-boundary behavior for expiry versus release/capture and a broad audit-event retry matrix remain unverified.

### 4.7 Invalid currency and account mapping — VERIFIED for covered rules

**Evidence:** ledger currency-policy tests, customer-account opening/mapping tests, balance currency mismatch tests, V15/V16 guards, and transaction-engine currency checks.

The implementation rejects:

- unconfigured journal currencies;
- account/base-currency mismatches;
- reservation currency mismatches;
- missing customer-account control mappings;
- inactive/non-leaf ledger accounts where posting is prohibited; and
- mismatched capture currency or account mapping.

No new accounting behavior was invented. Any future multi-currency or duplicate-account policy remains a product/accounting-policy decision.

**Status:** VERIFIED for current rules; future policy-dependent behavior remains UNVERIFIED.

### 4.8 Audit and cross-module state consistency — VERIFIED for covered paths; PARTIAL overall

**Evidence:** `AuditEventService`, audit tests, transaction-engine tests, account tests, balance tests, and the remediation report.

Normal audit events participate in the surrounding financial transaction. The tests verify audit events for successful posting, account movement linking, reversal linking, reservation capture, operation success, operation failure, rollback, and concurrent operation outcomes. They also verify that a failure after capture does not leave a completion audit event.

**Status:** VERIFIED for tested success/failure/reversal paths; PARTIAL across all possible datastore outages, process termination points, and future modules.

**Remaining risk:** failure while recording the separate FAILED-state transaction or its audit event has not been simulated.

### 4.9 Independent reconciliation service/report — NOT_IMPLEMENTED

No standalone scheduled or on-demand reconciliation command/report was found in the reviewed scope. Current reconciliation is synchronous and defensive: account balance reads, reservation insertion, posting listeners, and capture checks compare the subledger aggregate to the GL aggregate and fail closed on divergence.

This is not treated as a confirmed defect because no such reporting capability is currently part of the implemented product contract. It is a material operational gap before production financial operations.

**Policy decision required:** whether reconciliation is a read-only diagnostic report, a blocking control, or both; its scheduling, alerting, repair authority, and evidence retention must be approved before implementation.

## 5. Changes made and rationale

Only one source file was changed for this task:

### `src/test/java/com/example/platform/CustomerAccountIntegrationTests.java`

Added PostgreSQL assertions after the existing funding and reversal flow:

1. Normal posting assertion joins the movement, entry, account control mapping, and GL line and checks status, source, source ID, currency, side, and amount.
2. Reversal assertion joins reversal movement to original movement, reversal entry, and GL line and checks reversal linkage, source metadata, currency, equal amount, and opposite side.

These assertions close an evidence gap without changing production logic or accounting rules.

### `FINANCIAL_RECONCILIATION_REVIEW.md`

This report documents evidence, statuses, changes, test commands/results, risks, policy decisions, and Git state.

No production Java source, migration, schema, REST endpoint, user-facing message, localization resource, transfer, payment, loan, card, or financial product was added or changed.

## 6. Test commands and actual results

### Focused PostgreSQL integration tests

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=LedgerAccountingIntegrationTests,CustomerAccountIntegrationTests,CustomerAccountBalanceIntegrationTests,FinancialOperationEngineIntegrationTests test
```

Actual result:

```text
Tests run: 40
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

Breakdown:

```text
CustomerAccountBalanceIntegrationTests: 6
CustomerAccountIntegrationTests:        3
FinancialOperationEngineIntegrationTests: 14
LedgerAccountingIntegrationTests:       17
```

### Full verification suite

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B verify
```

Actual final result:

```text
Tests run: 150
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

Flyway validated all 18 existing migrations against `localhost:5433/platform_test` and reported the schema at version 18 and up to date. No migration was added or executed by this task.

The suite continues to emit the known scheduler probe log for the intentional `DevProfileConfigurationTests` datasource at `127.0.0.1:1`; this is test-profile isolation noise and did not fail the build. The financial tests used the isolated PostgreSQL database at `localhost:5433/platform_test`.

### Final diff validation

`git diff --check` completed successfully.

## 7. Remaining risks and policy decisions

1. **Independent reconciliation reporting:** NOT_IMPLEMENTED. Decide whether a read-only divergence report, blocking control, or both is required before production financial operations.
2. **Crash/restart boundaries:** UNVERIFIED. A process/session failure matrix is still needed for operation creation, posting, capture, audit, and failure-state recording.
3. **Stress beyond two contenders:** PARTIAL. Current tests prove two-contender serialization, not high-volume load or soak behavior.
4. **Expiry boundary:** UNVERIFIED. Release, expiry, and capture at an exact database-clock boundary need a controlled-clock policy/test.
5. **Recovery versus reversal:** the current state model permits reversal only for COMPLETED operations and recovery only for FAILED operations; no new cross-state behavior was invented.
6. **Future accounting policy:** multi-currency settlement, duplicate profile/currency accounts, non-customer GL reversals, and repair authority require explicit professional/accounting approval.
7. **Production readiness:** passing tests do not establish production readiness, regulatory compliance, external settlement correctness, or authorization for domestic transfers.

## 8. Final decision and exactly one next step

**Final decision:** The covered GL/subsidiary-ledger/reversal/reservation/transaction-engine paths have sufficient test evidence for this remediation checkpoint, and no confirmed in-scope production defect remains. The financial core is still not approved for domestic transfers or production use solely because these tests pass.

**Exactly one recommended next step:** obtain explicit accounting and operations approval for the specification of a read-only independent reconciliation report, including its divergence rules, scheduling, alerting, repair authority, and evidence retention, before implementing that report in a dedicated task.
