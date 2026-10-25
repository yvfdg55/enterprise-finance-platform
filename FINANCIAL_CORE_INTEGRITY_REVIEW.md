# Financial Core Integrity Review

**Project:** Enterprise Finance Platform
**Audit type:** Focused read-only integrity audit before domestic-transfer implementation
**Date:** 2026-10-24
**Database scope:** Isolated PostgreSQL test database only (`localhost:5433/platform_test`)
**Production access:** None
**Changes during audit:** No production source changes, no historical migration changes, no new migration, no transfer/payment implementation

## Executive decision

The financial core has substantial evidence for its existing ledger, customer-account, balance/reservation, workflow, audit, and local transaction-engine invariants. The existing test suite also covers several important concurrency and rollback paths.

However, the evidence is not sufficient to authorize domestic transfers or to claim production readiness. The principal remaining gaps are adversarial transaction-engine debit races, an injected failure specifically between reservation capture and ledger-posting commit, concurrent recovery attempts, and broader cross-module failure/audit consistency checks.

**Decision: PARTIAL — proceed only to a dedicated remediation phase; do not authorize domestic transfers from this audit.**

## Scope and method

The audit inspected the current implementation, database constraints/triggers, repositories, services, event listeners, workflow and audit services, and existing integration tests. Confirmed findings are separated from missing evidence; a missing test is not treated as a confirmed defect.

The audit started by inspecting Git and preserved the pre-existing state:

```text
## main...origin/main
 M src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

Those existing changes were not modified. This audit added only this report.

## Status legend

- **VERIFIED:** Implementation and tests provide direct evidence for the stated invariant.
- **PARTIAL:** Some evidence exists, but a material scenario or boundary is not directly covered.
- **NOT_IMPLEMENTED:** The capability is intentionally absent from the current project.
- **UNVERIFIED:** The code or tests do not provide enough evidence to conclude safely.

## A. Ledger and double-entry accounting

### A1. Balanced posting, precision, currency separation — VERIFIED

**Evidence:**

- `src/main/java/com/example/platform/ledger/application/LedgerJournalService.java:177-230,233-249`
- `src/main/resources/db/migration/V13__create_ledger_accounting_core.sql:4-11,30-68,257-320`
- `src/test/java/com/example/platform/LedgerAccountingIntegrationTests.java:128-171,377-489`

The service normalizes amounts using the configured currency policy, requires positive amounts and at least two lines, and compares total debits and credits after normalization. Database constraints require a configured currency, positive finite-scale line amounts, valid sides, entry/line currency consistency, and draft-only line mutation. The tests cover configured rounding, unbalanced amounts, unconfigured currencies, invalid amounts, currency separation, database finite-number rejection, and posted-entry balance checks.

**Existing coverage:** Direct service and PostgreSQL boundary tests; posted-entry balance query over the test dataset.

**Missing scenarios:** No evidence of a property-based or high-volume multi-line balance test, and no independent reconciliation job/test over arbitrary historical data.

**Financial impact/severity:** Low residual risk for the tested posting paths; medium if a future posting path bypasses the service and database trigger assumptions.

**Acceptance criterion:** For a generated corpus of valid and invalid journals across configured currencies and 2–500 lines, every committed POSTED/REVERSED entry has equal debit and credit totals at the currency scale; every invalid or mismatched journal commits zero lines and zero entry state.

### A2. Idempotency, atomicity, posted-entry protection, reversal — VERIFIED for covered paths

**Evidence:**

- `src/main/java/com/example/platform/ledger/application/LedgerJournalService.java:90-169,251-291`
- `src/main/java/com/example/platform/ledger/persistence/LedgerJournalRepository.java:58-105`
- `src/main/resources/db/migration/V13__create_ledger_accounting_core.sql:73-78,161-255`
- `src/test/java/com/example/platform/LedgerAccountingIntegrationTests.java:173-264,266-375,489-531`

Idempotency claims are keyed by a hashed key and request hash under row locking. Posted entries and lines are protected by database triggers. Reversal creation locks and validates the original, links the reversal, marks the original REVERSED, and prevents a second reversal. Tests cover duplicate requests, changed payload conflicts, concurrent identical requests, concurrent posting races, concurrent reversals, rollback after partial line failure, audit-failure rollback, and direct mutation/deletion rejection.

**Existing coverage:** Strong integration coverage, including PostgreSQL concurrency and rollback.

**Missing scenarios:** No stress test beyond two contenders; no crash/restart recovery test while a posting transaction is in flight; no explicit database-level test for every possible illegal status transition beyond the tested mutations.

**Financial impact/severity:** Medium residual operational risk, not a confirmed defect.

**Acceptance criterion:** Under at least 20 concurrent identical and conflicting requests, exactly one valid posting/reversal is committed per idempotency key, all other results are deterministic, and no orphan idempotency claim or partial journal remains after injected connection/session failure.

## B. Customer accounts and subsidiary ledger

### B1. Account opening, activation prerequisites, and workflow separation — VERIFIED

**Evidence:**

- `src/main/java/com/example/platform/accounts/application/CustomerAccountService.java:65-101,118-209`
- `src/main/resources/db/migration/V15__create_customer_accounts_module.sql:32-51,75-146,181-257`
- `src/test/java/com/example/platform/CustomerAccountIntegrationTests.java:136-255`

Opening requires an active identity, a matching customer profile/type, an approved and resource-scoped opening workflow, and an immutable ledger mapping. Accounts open as PENDING_ACTIVATION. Activation requires an approved account workflow and current approved KYC. State changes are guarded by append-only workflow actions and database transition triggers. The tests verify approval-before-opening, KYC-before-activation, rejection of posting to a pending account, successful funding after activation, and close-only-at-zero behavior.

**Existing coverage:** Direct service, database-trigger, workflow, KYC, and HTTP authorization coverage.

**Missing scenarios:** No explicit concurrent activation/freeze/close race test across different workflow requests; no explicit duplicate-account business rule test for the same profile/currency if such a rule is intended.

**Financial impact/severity:** Medium if account-state races or an undocumented duplicate-account policy matter to future products; no confirmed defect in the implemented state guards.

**Acceptance criterion:** Concurrent state transitions on one account must produce one legal transition, one matching approved workflow action, and no orphan action or impossible status; the product decision on duplicate profile/currency accounts must be explicit and enforced or explicitly allowed.

### B2. Subsidiary-ledger linkage and GL reconciliation — VERIFIED for posting/reversal paths; broader evidence PARTIAL

**Evidence:**

- `src/main/java/com/example/platform/accounts/application/CustomerAccountLedgerPostingListener.java:40-124`
- `src/main/resources/db/migration/V15__create_customer_accounts_module.sql:159-179,270-330`
- `src/main/java/com/example/platform/accounts/application/CustomerAccountService.java:211-220`
- `src/test/java/com/example/platform/CustomerAccountIntegrationTests.java:191-254`

The BEFORE_COMMIT listener requires an active account, one matching control-account line, matching currency/source/status, and records a movement. The database movement guard requires a posted/reversed entry in the base currency and exactly one matching control-account line. Account balance reads reconcile the account subledger total to both the control-account aggregate and general ledger balance. Reversals are linked to the original movement and tested back to zero.

**Existing coverage:** Funding, reversal, direct movement mutation/deletion rejection, and balance reconciliation.

**Missing scenarios:** No exhaustive corruption matrix for mismatched account, side, amount, currency, source, reversal linkage, or duplicate movement combinations; no independent scheduled reconciliation process is present in the inspected scope.

**Financial impact/severity:** High if a bypass or future module creates an inconsistent subsidiary movement; current guards reduce the risk for tested paths.

**Acceptance criterion:** A corruption matrix covering each linkage field must reject every mismatch and leave both ledgers and all audit/transaction states unchanged; a reconciliation command/report must identify zero divergence on clean data and deterministically identify an injected divergence without repairing it silently.

## C. Book balance, available balance, and reservations

### C1. Available-balance calculation and reservation lifecycle — VERIFIED for covered paths

**Evidence:**

- `src/main/java/com/example/platform/balance/application/CustomerAccountBalanceService.java:61-122,125-205,231-270`
- `src/main/java/com/example/platform/balance/persistence/CustomerAccountBalanceRepository.java:75-169`
- `src/main/resources/db/migration/V16__create_account_balance_reservations.sql:219-344`
- `src/test/java/com/example/platform/CustomerAccountBalanceIntegrationTests.java:136-353`

The implementation calculates accounting/book balance from posted customer subledger movements, reconciles subledger to GL, subtracts active non-expired reservations, and adds the configured overdraft limit. Reservation insert, release, expiry, and capture are protected by account-row locking, status predicates, immutable identity fields, exact currency/amount checks, and database triggers. The tests cover idempotent reservation creation, release, expiration, capture, immutable reservation records, currency mismatch, policy approval, and account floor enforcement.

**Existing coverage:** Direct lifecycle tests and PostgreSQL constraints/triggers.

**Missing scenarios:** No clock-controlled test for simultaneous expiry and release/capture at the exact boundary; no long-running lock/timeout behavior test; no direct assertion that every lifecycle transition has exactly one audit event under retry/failure.

**Financial impact/severity:** Medium residual risk at time boundaries and operational failure; no confirmed lifecycle defect from the inspected paths.

**Acceptance criterion:** At a fixed database clock boundary, release, expiry, and capture must resolve to one deterministic terminal status; repeated requests must produce one terminal transition and one corresponding audit event; no active reservation may remain counted after its expiry.

### C2. Concurrent reservations — VERIFIED

**Evidence:**

- `src/main/java/com/example/platform/balance/application/CustomerAccountBalanceService.java:93-116`
- `src/main/resources/db/migration/V16__create_account_balance_reservations.sql:234-277`
- `src/test/java/com/example/platform/CustomerAccountBalanceIntegrationTests.java:196-215`

Reservation creation locks the customer account before calculating available funds, and the test runs concurrent reservations that together exceed the available amount. Exactly one succeeds and active holds do not exceed the balance floor.

**Missing scenarios:** The test uses two contenders and reservation creation, not concurrent Transaction Engine debits that may perform work, post a journal, and capture in one outer transaction.

**Financial impact/severity:** High if a future transaction path reads available balance without the same account lock or reservation protocol.

**Acceptance criterion:** Concurrent Transaction Engine debits against the same account must serialize on the account/reservation invariant and must never commit a negative available balance or more captured debit than the permitted funds.

## D. Transaction Engine and recovery

### D1. Local transaction atomicity, idempotency, recovery equivalence — VERIFIED for covered paths

**Evidence:**

- `src/main/java/com/example/platform/transactionengine/application/FinancialOperationService.java:69-108,127-197,200-336`
- `src/main/resources/db/migration/V17__create_transaction_engine.sql`
- `src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql`
- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java:156-345`

The service executes local work in a REQUIRES_NEW transaction, locks the operation, moves it through PROCESSING, validates the exact posted account entry and reservation result, and commits local effects and audit events together. Runtime failures roll back local effects and are recorded as a sanitized FAILED state in a separate transaction. Existing tests cover idempotent initiation, successful posting/capture/audit, local-work rollback, linked recovery, concurrent execution, insufficient funds, reversal, authorization, and the V18 mismatch fields.

V18 now makes the database recovery trigger compare the same request-equivalence fields as Java, including NULL-safe reference fields and `requires_available_funds`.

**Existing coverage:** Strong targeted integration coverage, including the previously fixed V18 defect.

**Missing scenarios:** No injected failure specifically after capture has been applied but before the outer transaction commits; no concurrent `initiateRecovery` race for the same failed operation; no recovery race with a concurrent retry or reversal; no failure-injection test for failure while writing the separate FAILED-state transaction or its audit event.

**Financial impact/severity:** High residual risk because these are precisely the boundaries that could produce stuck states or an incorrectly recovered financial operation; this is missing evidence, not a confirmed defect.

**Acceptance criterion:** For each injected failure point before commit, after ledger posting, after capture, during audit, and during failure-state recording, the final database must contain either the complete intended atomic outcome or the original operation plus a deterministic FAILED/RETRY state—never a posted entry without its matching reservation/subledger/operation linkage.

### D2. Duplicate requests and retries — PARTIAL

**Evidence:**

- Idempotency paths are implemented in `FinancialOperationService.java:217-251` and `FinancialOperationRepository.java`.
- Existing coverage is `FinancialOperationEngineIntegrationTests.java:156-170,250-279`.

Identical initiation and concurrent execution are tested. Recovery uses a new idempotency key and V18 protects request equivalence.

**Missing scenarios:** There is no explicit concurrent recovery test, no retry after a process crash between operation creation and execution, and no test of same-key behavior after a partially completed external caller interaction.

**Financial impact/severity:** High for future transfer orchestration; not sufficient evidence for transfer use.

**Acceptance criterion:** Concurrent and repeated initiation, execution, and recovery requests must converge to one operation graph with one permitted ledger/reservation outcome and deterministic conflict responses for changed payloads.

## E. Workflow approvals and audit events

### E1. Workflow approval separation, ordering, expiry, and concurrency — VERIFIED for covered paths

**Evidence:**

- `src/main/java/com/example/platform/workflow/application/WorkflowService.java:54-93,140-252`
- `src/main/resources/db/migration/V11__create_workflow_approval_module.sql`
- `src/test/java/com/example/platform/WorkflowIntegrationTests.java:90-248`

Workflow creation checks requester authority and active ownership. Decisions lock the request, reject creator/owner self-approval, require the current step authority, prevent an approver from acting twice, and use conditional state updates. Tests cover self-approval, ordered multi-step approval, unauthorized access, rejection, cancellation, expiry, and concurrent decisions.

**Existing coverage:** Direct and HTTP-level tests with audit assertions.

**Missing scenarios:** No cross-module test proving that every financial action route requires the exact workflow request type/resource pair under concurrent approval/revocation timing.

**Financial impact/severity:** High if a financial action accepts a semantically wrong approval; current account-action code does perform exact resource/type checks.

**Acceptance criterion:** For every financial mutation, an approved workflow must match action type, resource type, resource ID, and current state; concurrent approval/rejection/cancellation must yield one terminal decision and exactly one accepted business action.

### E2. Audit event integrity and consistency — PARTIAL

**Evidence:**

- `src/main/java/com/example/platform/audit/application/AuditEventService.java:30-80`
- `src/test/java/com/example/platform/AuditEventIntegrationTests.java:90-180`
- Audit calls in ledger, accounts, balance, workflow, and transaction-engine services.

Audit writes are mandatory in the caller transaction for normal mutations (`Propagation.MANDATORY`); standalone audit writes are explicitly separate (`REQUIRES_NEW`). Database tests verify immutable audit records, restricted reads, actor/source/correlation fields, and sensitive-payload exclusions. Financial services record state transitions and outcomes for the tested paths.

**Missing scenarios:** No complete cross-module audit completeness test enumerates every success, rejection, rollback, recovery, reversal, expiry, and retry path. There is also no injected audit-store failure test for every service boundary.

**Financial impact/severity:** Medium to high evidentiary and operational risk: missing or non-atomic audit events can impair reconstruction of a financial incident even if balances remain correct.

**Acceptance criterion:** A scenario matrix must show exactly the required audit events for each financial state transition, zero committed audit events for rolled-back mutations, and deterministic standalone/system events for expiry and failure recording.

## F. Adversarial and failure-scenario coverage matrix

| Required scenario | Current status | Evidence / gap | Severity | Measurable acceptance criterion |
|---|---|---|---|---|
| Concurrent debits against one available balance | PARTIAL | Concurrent reservations are tested; concurrent full Transaction Engine debits are not | High | N concurrent debits commit only within the permitted available balance, with no negative available balance and no unmatched capture |
| Duplicate requests and retries | PARTIAL | Initiation/execution idempotency is tested; concurrent recovery/crash retry is not | High | Same request graph converges deterministically; changed payloads always conflict; no duplicate posted entry |
| Failure between reservation capture and ledger posting | PARTIAL | Atomic same-transaction capture/posting and wrong-debit rejection are tested; injected mid-boundary failure is absent | High | Every injected boundary failure leaves no capture without its exact posted debit and no posted debit without operation linkage |
| Reversal and recovery edge cases | PARTIAL | Normal reversal, failed-work recovery, and V18 field mismatch are tested; concurrent recovery/reversal is not | High | Recovery/reversal races yield one legal terminal graph and preserve original failed/reversed records |
| Invalid account states and currency mismatches | VERIFIED for covered paths | Pending-account posting, inactive account, KYC, and currency mismatch paths are tested and guarded in code/DB | Medium | Every invalid state/currency request commits no financial side effect and emits the defined rejection audit outcome |
| Unauthorized or self-approved operations | VERIFIED for covered paths | Workflow self-approval, account permissions, balance privacy, and transaction authorities are tested | High | Unauthorized/self-approved financial actions are rejected before mutation and cannot create a committed audit success event |
| Inconsistent ledger and subsidiary-ledger records | PARTIAL | Database guards and normal reconciliation are tested; full corruption matrix/reconciliation process is absent | High | All field-level inconsistencies are rejected or detected with zero silent repair and a deterministic reconciliation result |

## G. Test execution evidence

The isolated database was confirmed before running tests; no production database was contacted and no migration was executed manually. The existing migration set was not changed during this audit.

Exact command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B verify
```

Actual result:

```text
Tests run: 143
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

The run also emitted a scheduler connection warning while `DevProfileConfigurationTests` was active:

```text
Connection to 127.0.0.1:1 refused
```

The source of that URL is confirmed in `src/test/java/com/example/platform/DevProfileConfigurationTests.java:55-66`, where an intentionally unreachable dev-profile probe is configured. The financial test profile itself points to `localhost:5433/platform_test` in `src/main/resources/application-test.yml:4-14`. Therefore this is **not classified as a confirmed financial-core defect**, but it is an **UNVERIFIED test-isolation/operational-noise finding** because the enabled scheduled workflow task logged a connection error during the full suite.

Acceptance criterion for this auxiliary finding: profile-isolation tests must run without a production-like scheduler attempting to use the intentionally unreachable probe datasource, or the scheduler must be explicitly disabled/mocked in that configuration test; the full suite must contain no unexpected connection-refused error logs.

## H. Files changed by this audit

Only the requested report was added:

- `FINANCIAL_CORE_INTEGRITY_REVIEW.md`

The following pre-existing changes were preserved exactly and were not part of this audit:

- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
- `src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql`
- `TRANSACTION_RECOVERY_FIX_REPORT.md`

No Java production source, V1–V18 migration, transfer/payment code, or financial-product code was changed.

## Final decision and exactly one next step

**The financial core is not yet supported by sufficient evidence to proceed directly to domestic-transfer implementation or authorization.** The existing core is strong for the tested invariants, but the high-impact failure and concurrency gaps above must be closed first.

**Exactly one next step:** Open a dedicated remediation phase whose single deliverable is an adversarial PostgreSQL integration-test suite for the acceptance criteria in sections C2, D1/D2, and E2, including deterministic failure injection and concurrent Transaction Engine debit/recovery scenarios; do not implement domestic transfers in that phase.
