# Financial Reconciliation Rule Set v1 — Approval and Freeze Record

**Project:** Enterprise Finance Platform
**Task:** Prompt 008 — Reconciliation Rule Set v1 Approval and Freeze
**Record type:** Documentation-only approval matrix and deterministic-rule freeze record
**Date:** 2026-10-24
**Repository:** `main`, HEAD `755ce3221b252b73dc6f2f06ae03a346bb83d90b`
**Implementation status:** Reconciliation engine is **NOT_IMPLEMENTED**
**Professional approvals:** None evidenced in the repository or task input
**Production access:** none
**External financial services:** none

> `APPROVED` in the matrix below means **approved for inclusion in the deterministic Rule Set v1 specification based on repository evidence only**. It does not mean accounting, business, security, legal, privacy, regulatory, or operational approval has been granted. Those domains remain explicitly tracked in Section 8.

## 1. Executive summary

The existing repository provides deterministic database and application invariants for several local financial paths. V13 validates balanced journals, currency/precision constraints, active leaf-account posting, posted-entry protection, and exact reversal construction. V15 validates customer-account mappings and requires a subsidiary movement to match the account control line, source, currency, side, amount, and reversal relationship. V16 validates reservation lifecycle fields and exact capture against a posted customer-account debit. V17 validates transaction-operation state fields and completed-operation effect references. V18 aligns recovery request equivalence with the Java implementation and enforces one failed parent per recovery.

These facts support a narrow Rule Set v1 freeze for deterministic, read-only detection. They do not support freezing rules that depend on unresolved accounting policy, legacy-data interpretation, severity/escalation policy, retention law, scheduling, privacy access, or future repair authority.

### Rule Set v1 disposition

- **Frozen deterministic candidates:** 15 rule IDs. These may be implemented only after the read-only technical safeguards and non-professional approvals in Section 7 are completed. They remain disabled in production until the responsible domain approves the operational use of the report.
- **Conditional candidates:** 6 rule IDs. They require an explicitly approved interpretation or must run only as a narrower deterministic subset.
- **Blocked/excluded from v1:** 4 rule IDs or broad forms of rules. They must not be implemented as definitive findings until professional policy is recorded.
- **No automatic repair:** all categories remain detection-only.

No professional approval is claimed. The record freezes a specification boundary, not a production authorization.

## 2. Evidence inspected

### 2.1 Git state before this record

The working tree was inspected before writing this document:

```text
## main...origin/main
 M src/main/java/com/example/platform/config/LocaleConfiguration.java
 M src/test/java/com/example/platform/ApiErrorHandlingIntegrationTests.java
 M src/test/java/com/example/platform/CustomerAccountIntegrationTests.java
 M src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java
 M src/test/java/com/example/platform/LocalizationIntegrationTests.java
?? BILINGUAL_LOCALIZATION_REPORT.md
?? FINANCIAL_CORE_INTEGRITY_REVIEW.md
?? FINANCIAL_CORE_REMEDIATION_REPORT.md
?? FINANCIAL_RECONCILIATION_REVIEW.md
?? FINANCIAL_RECONCILIATION_SPECIFICATION.md
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

```text
HEAD: 755ce3221b252b73dc6f2f06ae03a346bb83d90b
755ce32 2026-10-24T02:22:04+00:00 docs: add project status and roadmap audit
```

All staged, unstaged, and untracked changes were preserved. The only intended new artifact for this task is this approval record.

### 2.2 Reports reviewed

- `FINANCIAL_RECONCILIATION_SPECIFICATION.md`
- `FINANCIAL_CORE_INTEGRITY_REVIEW.md`
- `FINANCIAL_CORE_REMEDIATION_REPORT.md`
- `FINANCIAL_RECONCILIATION_REVIEW.md`
- `BILINGUAL_LOCALIZATION_REPORT.md`

### 2.3 Implementation and migration evidence

- `src/main/java/com/example/platform/ledger/application/LedgerJournalService.java`
- `src/main/java/com/example/platform/ledger/application/LedgerAccountPostingQueryService.java`
- `src/main/java/com/example/platform/ledger/persistence/LedgerJournalRepository.java`
- `src/main/java/com/example/platform/accounts/application/CustomerAccountLedgerPostingListener.java`
- `src/main/java/com/example/platform/accounts/application/CustomerAccountService.java`
- `src/main/java/com/example/platform/accounts/persistence/CustomerAccountRepository.java`
- `src/main/java/com/example/platform/balance/application/CustomerAccountBalanceService.java`
- `src/main/java/com/example/platform/balance/persistence/CustomerAccountBalanceRepository.java`
- `src/main/java/com/example/platform/transactionengine/application/FinancialOperationService.java`
- `src/main/java/com/example/platform/transactionengine/persistence/FinancialOperationRepository.java`
- `src/main/java/com/example/platform/audit/application/AuditEventService.java`
- `src/main/java/com/example/platform/audit/application/AuditQueryService.java`
- `src/main/java/com/example/platform/workflow/application/WorkflowService.java`
- `src/main/java/com/example/platform/privacy/application/PrivacyGovernanceService.java`
- Flyway migrations V1–V18, with special focus on V13–V18.

Relevant test evidence:

- `LedgerAccountingIntegrationTests`
- `CustomerAccountIntegrationTests`
- `CustomerAccountBalanceIntegrationTests`
- `FinancialOperationEngineIntegrationTests`
- `AuditEventIntegrationTests`
- `LocalizationIntegrationTests`
- `ApiErrorHandlingIntegrationTests`

### 2.4 Evidence status vocabulary

The repository evidence statuses remain distinct from approval statuses:

- **VERIFIED:** implementation and tests directly support the stated invariant.
- **PARTIAL:** some paths are covered, but a material boundary or historical scan is missing.
- **NOT_IMPLEMENTED:** the capability does not exist in the repository.
- **UNVERIFIED:** the repository does not establish the claim safely, or a required policy/approval is absent.

Approval statuses used in the matrix:

- **APPROVED:** safe to freeze as a deterministic Rule Set v1 specification candidate based on current schema/implementation evidence; not a professional approval.
- **REQUIRES_APPROVAL:** the rule can be designed, but its definitive production meaning depends on an explicit domain decision.
- **BLOCKED:** exclude from initial implementation until the required decision or technical prerequisite exists.
- **UNVERIFIED:** evidence is insufficient even to define a reliable deterministic predicate.

## 3. Verified foundation for the freeze

### 3.1 General Ledger

V13 defines `ledger_currency_policies`, `ledger_accounts`, `ledger_journal_entries`, `ledger_journal_lines`, and `ledger_idempotency_requests`. Journal entries have `DRAFT`, `POSTED`, and `REVERSED` states. Entry/line currencies are linked, lines are mutable only while the parent is a draft, and database triggers validate balance, precision, active leaf accounts, and reversal inversion before posting. The service also normalizes configured currencies and validates debit/credit equality.

### 3.2 Customer-account subsidiary ledger

V15 defines immutable customer-account mappings and `customer_account_ledger_movements`. A movement references one ledger entry, one customer account, one currency, a side, an amount, and optionally an original movement for reversal. The `BEFORE_COMMIT` listener and database trigger validate active-account status, source code/source ID, base currency, control-account line count, side, amount, and reversal linkage. The current suite explicitly asserts normal posting and reversal field equality.

### 3.3 Reservations

V16 defines reservation states `ACTIVE`, `RELEASED`, `CAPTURED`, and `EXPIRED`, with state-dependent timestamp and capture-link constraints. Capture must reference a posted non-reversal customer-account debit with matching account, currency, amount, debit side, and exactly one control line. Reservation creation locks the account before calculating available funds in the current service.

### 3.4 Financial operations and recovery

V17 defines operation states, effect references, timestamps, result/failure codes, and state guards. Completed funded operations require a captured reservation; failed/processing states cannot carry the completed effect references under the schema contract. A partial unique index limits recovery to one child per parent. V18 compares recovery request-equivalence fields, including NULL-safe reference values and `requires_available_funds`.

### 3.5 Existing bilingual foundation

`BILINGUAL_LOCALIZATION_REPORT.md` records verified `en`, `ar`, and regional Arabic behavior, 132 matching keys in each bundle, deterministic English fallback, safe missing-key fallback, and stable language-independent error codes. No localization implementation is changed by this task.

## 4. Rule Set v1 approval matrix

The matrix freezes the rule’s purpose, actual source evidence, deterministic condition, expected severity, false-positive risks, evidence, responsible domain, and approval disposition. Any rule marked `REQUIRES_APPROVAL`, `BLOCKED`, or `UNVERIFIED` is disabled/excluded from the initial definitive implementation.

### 4.1 General Ledger rules

| Rule ID / discrepancy code | Business purpose | Source tables and fields | Detection condition | Expected severity | Classification | False-positive risk | Required evidence | Responsible domain | Approval status |
|---|---|---|---|---|---|---|---|---|---|
| **GL-001 / `GL_UNBALANCED_POSTED_ENTRY`** | Confirm double-entry balance for committed entries. | `ledger_journal_entries.entry_id,status,currency_code,posted_at`; `ledger_journal_lines.entry_id,side,amount,currency_code,line_id`; `ledger_currency_policies.fraction_digits`. | For `POSTED`/`REVERSED`, debit total and credit total are not both positive and equal at configured precision, or fewer than two lines exist. | CRITICAL | DEFINITIVE | None for a committed snapshot if policy exists; do not scan `DRAFT` as posted failure. | Entry identity/status/currency, line IDs/accounts/sides/amounts, debit/credit totals, policy. | Accounting | **APPROVED** for deterministic freeze; no accounting approval claimed. |
| **GL-002 / `GL_CURRENCY_OR_PRECISION_MISMATCH`** | Prevent cross-currency or over-precision ledger evidence. | `ledger_journal_entries.currency_code`; `ledger_journal_lines.currency_code,amount`; `ledger_currency_policies`. | A posted/reversed line currency differs from entry currency, or amount violates the existing configured precision rule. | HIGH | DEFINITIVE if policy exists; otherwise MANUAL_REVIEW | Historical policy absence or later policy interpretation. | Entry, line, policy scale/rounding, raw amount, expected result. | Accounting | **APPROVED** for the narrow configured-policy predicate; missing-policy cases excluded. |
| **GL-003 / `GL_INVALID_POSTING_ACCOUNT`** | Identify posted lines not supported by a valid postable account. | `ledger_journal_lines.account_id`; `ledger_accounts.active,parent_account_id`; entry posting time. | Account is missing, a parent, or definitively not postable under the current posting contract. Later deactivation is not classified automatically until historical policy is approved. | HIGH | DEFINITIVE for missing/parent; MANUAL_REVIEW for historical status | An account legitimately deactivated after a valid historical posting. | Entry/line/account IDs, account status/parent, posting time, account history if available. | Accounting | **REQUIRES_APPROVAL**; exclude historical deactivation predicate from v1. |
| **GL-004 / `GL_REVERSAL_LINK_OR_INVERSION_MISMATCH`** | Confirm an exact, single reversal of a posted original. | `ledger_journal_entries.reversal_of_entry_id,status,currency_code,source_code,source_id`; paired `ledger_journal_lines`. | Reversal lacks one posted same-currency original, has an invalid link, has multiple direct reversals, or line pairs do not match account/line number/currency/amount with opposite sides. | CRITICAL | DEFINITIVE | Non-customer entries have no customer subledger movement; this rule is GL-only. | Original/reversal entries, links, statuses, line-pair comparison, timestamps. | Accounting | **APPROVED** for existing reversal constraints. |
| **GL-005 / `GL_DUPLICATE_OR_INCOHERENT_POSTING_REFERENCE`** | Detect duplicate or contradictory posting identity. | `ledger_journal_entries.reference,source_code,source_id,correlation_id`; `ledger_idempotency_requests.idempotency_key_hash,request_hash,entry_id`. | Database uniqueness/foreign-key relationships are violated, or idempotency points to a missing/different entry. Do not infer that same source identity is always duplicate unless the source contract says so. | HIGH | DEFINITIVE for relational violation; MANUAL_REVIEW for business-source duplicates | A future product may legitimately post multiple entries for one source. | All conflicting IDs/references, source fields, idempotency rows, correlation IDs. | Accounting + Operations | **REQUIRES_APPROVAL**; only schema/idempotency integrity subrule may be enabled. |

### 4.2 Customer-account subsidiary-ledger rules

| Rule ID / discrepancy code | Business purpose | Source tables and fields | Detection condition | Expected severity | Classification | False-positive risk | Required evidence | Responsible domain | Approval status |
|---|---|---|---|---|---|---|---|---|---|
| **SUBLEDGER-001 / `SUBLEDGER_ORPHAN_MOVEMENT`** | Ensure every movement has one valid posted source entry. | `customer_account_ledger_movements.movement_id,ledger_entry_id`; `ledger_journal_entries.entry_id,status`. | Movement has no source entry, or its source entry is not `POSTED`/eligible `LEDGER_REVERSAL` under the current contract. | HIGH | DEFINITIVE | Historical data created before the current schema may need a separate legacy exception, which is not assumed here. | Movement ID/entry ID, source status, source metadata, snapshot. | Accounting | **APPROVED** for the current-schema predicate; legacy rows require separate review. |
| **SUBLEDGER-002 / `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH`** | Ensure a movement belongs to the account and configured GL control account it represents. | Movement account/currency; `customer_accounts.account_id,base_currency,ledger_control_account_id`; `customer_account_ledger_mappings`; entry source; control line. | Account is missing; movement currency differs from base currency; normal entry source is not `CUSTOMER_ACCOUNT`/same account; or its line is not the configured control account. | CRITICAL | DEFINITIVE | Legacy mapping changes are append-only in current schema; historical interpretation still needs a data policy. | Movement, account, mapping, entry, control line, currency. | Accounting | **APPROVED** for current mapping contract; historical mapping policy remains open. |
| **SUBLEDGER-003 / `SUBLEDGER_LINE_VALUE_MISMATCH`** | Ensure movement side/amount/currency equals exactly one control line. | Movement `side,amount,currency_code`; `ledger_journal_lines`; entry ID/control account. | Matching control-line count is not exactly one, or side/amount/currency differs. | CRITICAL | DEFINITIVE | None for a committed current-contract posting. | Movement values, all candidate lines, count, policy. | Accounting | **APPROVED**. |
| **SUBLEDGER-004 / `SUBLEDGER_REVERSAL_LINK_MISMATCH`** | Ensure subsidiary reversal is the exact inverse of the original movement. | Movement `reversal_of_movement_id`; original/reversal entries; control lines; accounts. | Missing/wrong original movement, account/currency/amount mismatch, same side, wrong `LEDGER_REVERSAL` source, or wrong original-entry link. | CRITICAL | DEFINITIVE | Non-customer reversal is outside this rule. | Original/reversal movement and entry IDs, links, lines, sides, amounts, currencies. | Accounting | **APPROVED** for current supported reversal contract. |
| **SUBLEDGER-005 / `SUBLEDGER_MISSING_MOVEMENT` / `SUBLEDGER_DUPLICATE_MOVEMENT`** | Ensure every eligible customer-account GL effect has exactly one movement. | Posted customer-account entries/lines; movements; customer accounts/mappings. | Eligible posted non-reversal entry has zero movements, or more than one movement despite the unique current-schema contract; customer-account reversal with an original movement has zero/multiple reversal movements. | HIGH | DEFINITIVE within current source contract | A future source type may use a different subledger contract; an entry outside customer-account scope must not be included. | Entry/source/control line, account, movement count, linked audit evidence. | Accounting | **APPROVED** for `CUSTOMER_ACCOUNT` source only. |
| **SUBLEDGER-006 / `SUBLEDGER_CONTROL_BALANCE_DIVERGENCE`** | Compare aggregate subsidiary balances with mapped GL control balances. | Movements; customer accounts/mappings; GL lines/entries; currency policy. | Sum of eligible movements differs from mapped control-account GL sum for the same currency. | CRITICAL | DEFINITIVE for same mapped currency; MANUAL_REVIEW for historical/multi-currency interpretation | Offset errors can hide without component evidence; cross-currency aggregation is not allowed. | Aggregate totals plus complete component IDs/lines and mapping. | Accounting | **REQUIRES_APPROVAL** for initial operational use; narrow same-currency report may be enabled only after sign-convention approval. |

### 4.3 Reservation and available-funds rules

| Rule ID / discrepancy code | Business purpose | Source tables and fields | Detection condition | Expected severity | Classification | False-positive risk | Required evidence | Responsible domain | Approval status |
|---|---|---|---|---|---|---|---|---|---|
| **RESERVATION-001 / `RESERVATION_ILLEGAL_STATE`** | Validate lifecycle state/timestamp integrity without treating active holds as errors. | Reservation state/timestamps/amount/currency; V16 state checks; current snapshot time. | State is outside `ACTIVE`, `RELEASED`, `CAPTURED`, `EXPIRED`, or its required timestamp/link nullability contradicts V16. | HIGH | DEFINITIVE for schema-contract contradiction | Exact expiry boundary and clock source; an active non-expired reservation is legitimate. | Reservation row, timestamps, expiry, status, snapshot cutoff, policy. | Operations + Accounting | **APPROVED** for existing state/nullability predicate; clock-boundary interpretation remains excluded. |
| **RESERVATION-002 / `RESERVATION_CAPTURE_POSTING_MISMATCH`** | Ensure captured funds correspond to one exact posted debit. | Reservation capture fields; `ledger_journal_entries`; control `ledger_journal_lines`; subsidiary movement; operation source. | `CAPTURED` lacks exactly one posted non-reversal customer-account debit matching account/currency/amount/debit side/control line and movement. | CRITICAL | DEFINITIVE | None for current capture contract; an approved future product may require a different source contract. | Reservation, entry, line count/values, movement, operation/source, capture audit event. | Accounting + Operations | **APPROVED** for current capture contract. |
| **RESERVATION-003 / `RESERVATION_DUPLICATE_CAPTURE_REFERENCE`** | Detect multiple reservations/operations claiming one capture effect. | Reservation `capture_ledger_entry_id`; operation `reservation_id,ledger_entry_id`; idempotency rows. | One capture entry is referenced by multiple reservations, or reservation/operation effect links conflict with current unique constraints. | HIGH | DEFINITIVE for relational conflict | Legacy repair or exceptional product behavior is not assumed. | All reservation/operation IDs, capture entry, idempotency records. | Operations + Accounting | **APPROVED** for schema/effect-reference predicate. |
| **RESERVATION-004 / `RESERVATION_AVAILABLE_BALANCE_DIVERGENCE`** | Confirm available-funds calculation is reproduced consistently. | Movements, reservations, balance policy head/version, account currency/status. | Recomputed book balance plus approved overdraft less active non-expired holds differs from the application-equivalent calculation. | HIGH | MANUAL_REVIEW at time boundary; definitive only after policy approval. | Expiry timing, policy version semantics, and whether legacy reservations count. | Account, policy, movement totals, reservation states/times, calculated components. | Accounting + Operations | **REQUIRES_APPROVAL**; disabled as a definitive v1 rule until clock/policy approval. |
| **RESERVATION-005 / `RESERVATION_SOURCE_NOT_TRACEABLE`** | Ensure reservation origins are auditable. | Reservation `source_type,source_id`; `transaction_engine_operations`; approved source contracts. | For `TRANSACTION_ENGINE`, source ID is missing or incompatible. Other source types are not classified until their product contract is approved. | MEDIUM | DEFINITIVE for transaction-engine source; MANUAL_REVIEW otherwise. | Future legitimate source types and external orchestration. | Reservation, source record, operation fields, rule-set version. | Operations | **REQUIRES_APPROVAL**; enable only the transaction-engine subrule after operations approval. |

### 4.4 Financial-operation rules

| Rule ID / discrepancy code | Business purpose | Source tables and fields | Detection condition | Expected severity | Classification | False-positive risk | Required evidence | Responsible domain | Approval status |
|---|---|---|---|---|---|---|---|---|---|
| **OPERATION-001 / `OPERATION_STATE_FIELD_MISMATCH`** | Validate V17 state/timestamp/code coherence. | `transaction_engine_operations.status,attempt_count,processing_started_at,completed_at,failed_at,reversed_at,result_code,failure_code,effect IDs`. | Any row violates the explicit V17 state checks, including effect references in an incompatible state. | HIGH | DEFINITIVE | Legacy rows predating V17 or an approved migration exception; none is assumed. | Complete operation row and referenced effect statuses. | Operations | **APPROVED** for current V17 contract. |
| **OPERATION-002 / `OPERATION_FINANCIAL_EFFECT_MISMATCH`** | Ensure completed operations have the effects required by their own flags. | Operation; linked entry/lines/movement; reservation; customer account; currency/amount. | `COMPLETED`/`REVERSED` lacks a valid posted customer-account entry, matching movement, or—when `requires_available_funds=true`—a captured exact reservation. | CRITICAL | DEFINITIVE for current operation contract. | Future operation types with different effects; current v1 scope is existing local customer-account operations only. | Operation, entry, lines, movement, reservation, account/currency/amount, audits. | Accounting + Operations | **APPROVED** for existing local transaction-engine contract. |
| **OPERATION-003 / `OPERATION_FAILED_WITH_FINANCIAL_EFFECT`** | Detect failed operations carrying effects contrary to V17. | Operation effect references; reservation source; linked entries/movements. | A visible `FAILED` operation has prohibited ledger/reservation references or a reservation/committed effect directly attributable to it under the current local contract. It does not attempt to infer unrelated ledger entries from account source alone. | CRITICAL | DEFINITIVE for direct prohibited references; broader hidden-effect scan excluded. | A future asynchronous effect model could intentionally retain compensating evidence. | Operation row, effect references, source-linked reservations, entry/movement statuses, audit. | Accounting + Operations | **APPROVED** only for the narrow direct-reference predicate; broader rule is BLOCKED. |
| **OPERATION-004 / `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH`** | Validate V17/V18 recovery relationship and equivalence. | Parent/recovery operation fields, including source/reference fields, amount/currency, fingerprint, available-funds flag, request hashes. | Recovery parent is not `FAILED`, multiple recovery children exist, or request-equivalence fields fail Java/V18 NULL-safe comparison. | HIGH | DEFINITIVE for current schema/Java contract. | Legacy row or future recovery semantics not represented by V18; none assumed. | Parent/recovery rows, all compared fields, hashes, statuses. | Operations | **APPROVED** for V18 contract. |
| **OPERATION-005 / `OPERATION_REVERSAL_LINK_MISMATCH`** | Validate completed-operation reversal relationship. | Operation original/reversal IDs/status; original/reversal GL entries and movements; reservation. | `REVERSED` operation lacks a posted reversal of its original entry, or the reversal link/status contradicts V17. Do not classify recovery-versus-reversal as a valid supported scenario. | CRITICAL | DEFINITIVE for supported states; MANUAL_REVIEW for unsupported cross-state combinations. | Future product state model; not assumed. | Operation, original/reversal entries, movements, reservation state, audit. | Accounting + Operations | **APPROVED** for supported state contract; unsupported combinations remain manual review. |
| **OPERATION-006 / `OPERATION_IDEMPOTENCY_OR_EFFECT_DUPLICATE`** | Detect incompatible idempotency/effect references. | Operation idempotency/request hashes; operation effect IDs; reservation/ledger uniqueness. | Database uniqueness or direct reference compatibility is violated. Same business source across different operations is not automatically classified. | HIGH | DEFINITIVE for relational conflict; MANUAL_REVIEW for source-level duplicates. | Future product retry policy. | Operation rows, hashes, effect IDs, source fields, audit. | Operations | **REQUIRES_APPROVAL**; only direct schema/reference conflicts may be enabled. |

## 5. Frozen deterministic Rule Set v1

The following rules are frozen as the initial deterministic specification boundary. “Frozen” means their predicates and evidence fields may be implemented without inventing a new accounting policy, provided the technical safeguards in Section 7 are implemented and independently tested.

| Frozen rule | Exact v1 scope | Excluded interpretation |
|---|---|---|
| `GL_UNBALANCED_POSTED_ENTRY` | `POSTED`/`REVERSED` entries, positive equal debit/credit totals, configured policy scale. | Drafts, missing-policy historical interpretation. |
| `GL_CURRENCY_OR_PRECISION_MISMATCH` | Entry/line currency and configured precision mismatch where a policy row exists. | Guessing scale when policy is missing. |
| `GL_REVERSAL_LINK_OR_INVERSION_MISMATCH` | Existing V13 exact reversal/link/inversion contract. | Recovery semantics or non-supported cross-state behavior. |
| `SUBLEDGER_ORPHAN_MOVEMENT` | Movement/source-entry existence and eligible committed status. | Legacy exception policy. |
| `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH` | Current customer-account base currency, source, control mapping, and line contract. | Historical mapping reinterpretation. |
| `SUBLEDGER_LINE_VALUE_MISMATCH` | Exactly one control line equal in side/amount/currency. | Cross-currency aggregation. |
| `SUBLEDGER_REVERSAL_LINK_MISMATCH` | Existing V15 customer-account reversal contract. | Non-customer GL reversals. |
| `SUBLEDGER_MISSING_MOVEMENT` / `SUBLEDGER_DUPLICATE_MOVEMENT` | Current `CUSTOMER_ACCOUNT` source entries with exact movement count. | Other source codes. |
| `RESERVATION_ILLEGAL_STATE` | V16 state/timestamp/nullability predicate. | Exact expiry-boundary interpretation. |
| `RESERVATION_CAPTURE_POSTING_MISMATCH` | Current exact capture contract. | Future source types. |
| `RESERVATION_DUPLICATE_CAPTURE_REFERENCE` | Direct duplicate capture/effect references. | Business-source duplicate policy. |
| `OPERATION_STATE_FIELD_MISMATCH` | V17 state-dependent fields and effect-reference checks. | Legacy data exception. |
| `OPERATION_FINANCIAL_EFFECT_MISMATCH` | Existing local transaction-engine completed effect contract. | Future operation types. |
| `OPERATION_FAILED_WITH_FINANCIAL_EFFECT` | Direct prohibited effect references/source-linked reservation only. | Inferring hidden effects from account-level source alone. |
| `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH` | V17/V18 parent, uniqueness, and request-equivalence rules. | New recovery semantics. |
| `OPERATION_REVERSAL_LINK_MISMATCH` | Existing completed-to-reversed V17 contract. | Recovery-versus-reversal as a supported state. |

These rules are **not yet operationally approved**. The deterministic freeze prevents implementation drift; it does not authorize a production report.

## 6. Rules excluded or blocked from initial implementation

The following remain out of the definitive v1 implementation:

1. **Historical account validity:** whether an account deactivated after posting remains valid for historical reconciliation.
2. **Business duplicate source references:** whether multiple entries for one source identity are legitimate for a future product.
3. **Aggregate control-balance divergence as an operational finding:** requires approved sign conventions, historical mapping treatment, and multi-currency policy.
4. **Available-balance divergence:** requires an approved database-clock/expiry boundary and policy-version interpretation.
5. **Generic reservation source traceability:** only the existing `TRANSACTION_ENGINE` subrule can be considered after operations approval; other sources are blocked.
6. **Broad failed-operation effect detection:** the current schema does not directly map every possible ledger effect to an operation; only direct prohibited references are deterministic.
7. **Generic idempotency/source duplicate detection:** schema conflicts are deterministic; business-level duplicate interpretation requires approval.
8. **Audit absence as a financial discrepancy:** audit events are evidence and quality signals, not automatically proof of a balance error.
9. **Severity escalation deadlines and alert recipients:** operational policy is absent from the repository.
10. **Retention periods and legal evidence rules:** no legal/regulatory period may be inferred.
11. **Automatic repair, reversal, release, expiry, or state transition:** explicitly excluded from Rule Set v1.

A blocked rule must produce no definitive finding in the initial implementation. At most, a future implementation may emit a clearly labelled `MANUAL_REVIEW` or `RECONCILIATION_MISSING_POLICY_OR_TIMESTAMP` result if that behavior is separately approved.

## 7. Read-only execution contract and remaining technical gates

### 7.1 Contract to freeze

The future implementation contract is:

```sql
BEGIN;
SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY;
SET LOCAL statement_timeout = '<approved bounded value>';
SET LOCAL lock_timeout = '<approved short value>';
```

Each reconciliation run must use one consistent PostgreSQL snapshot. `READ ONLY` prevents writes in the transaction, and `REPEATABLE READ` gives consistent visibility across queries on the same transaction. The contract must never claim that documentation alone enforces this behavior.

The report must not:

- write financial, account, movement, reservation, operation, audit, workflow, identity, or privacy tables;
- create a reversal;
- capture, release, or expire a reservation;
- change an operation state;
- update balances or mappings;
- automatically repair any discrepancy; or
- modify source records to make them appear reconciled.

### 7.2 Safeguards still requiring implementation and verification

The following are technical gates, not existing verified capabilities:

- dedicated database role with `SELECT` only on approved source tables/views;
- no table/function/sequence ownership and no DML/DDL/trigger privileges;
- separate run-manifest/result writer if persistence is approved, isolated from financial tables;
- application authorities for run, summary, detail, review, audit, and future repair approval;
- privacy classification and field minimization for detailed evidence;
- bounded statement/lock timeouts and stable keyset pagination;
- run-level snapshot identity and incomplete-run state;
- no clean status for partial/failed execution;
- permission tests that attempt prohibited DML in an isolated database;
- transaction/snapshot tests under concurrent posting/reservation changes;
- export encryption/access logging if detailed evidence is exportable; and
- audit events for run/request/view/review access, which are currently proposed rather than implemented.

### 7.3 Interrupted and failed runs

A timeout, connection loss, snapshot failure, or incomplete page must produce a new run result of `FAILED` or `INCOMPLETE`, never a clean result. Resuming must use a new run ID unless the same snapshot, rule-set version, and completed partition manifest can be proved. No retry may invoke a financial mutation.

## 8. Approval matrix and explicit outstanding decisions

No business, accounting, security, legal, privacy, compliance, or regulatory approval is evidenced. The status below is therefore a request for approval, not a statement of approval already granted.

| Decision | Current status | Owner | Effect if unresolved |
|---|---|---|---|
| Sign convention for GL/subledger aggregate rules | REQUIRES_APPROVAL | Accounting | `SUBLEDGER_CONTROL_BALANCE_DIVERGENCE` remains disabled. |
| Historical account deactivation and legacy data treatment | REQUIRES_APPROVAL | Accounting + Operations | `GL_INVALID_POSTING_ACCOUNT` historical predicate and legacy exceptions remain disabled. |
| Duplicate source/reference business policy | REQUIRES_APPROVAL | Accounting + Product/Operations | Broad `GL-005` and `OPERATION-006` source-duplicate predicates remain disabled. |
| Multi-currency aggregation/reporting | REQUIRES_APPROVAL | Accounting | No cross-currency aggregate comparison is allowed. |
| Exact expiry/cutoff clock semantics | REQUIRES_APPROVAL | Accounting + Operations | `RESERVATION-004` definitive detection remains disabled at boundaries. |
| Severity thresholds and escalation deadlines | REQUIRES_APPROVAL | Operations + Accounting | Alerting and SLA classification are not enabled. |
| Scheduled frequency and operational windows | REQUIRES_APPROVAL | Operations | Scheduled execution remains disabled. |
| Alert recipients and escalation ownership | REQUIRES_APPROVAL | Operations + Security | Automated alert delivery remains disabled. |
| Detailed evidence access and masking | REQUIRES_APPROVAL | Security + Privacy | Detail/report permissions remain unimplemented. |
| Legal/regulatory/compliance retention | UNVERIFIED | Legal + Compliance + Privacy | No retention period or compliance claim may be made. |
| Run result persistence/export model | REQUIRES_APPROVAL | Operations + Security + Privacy | No persistent/exported report contract is frozen. |
| Future repair approval and execution separation | REQUIRES_APPROVAL | Accounting + Operations + Security | Repair remains excluded and no repair authority is enabled. |
| Whether unresolved manual-review findings block a “clean” result | REQUIRES_APPROVAL | Accounting + Operations | Clean-report eligibility is not operationally approved. |
| New authorities and database grants | REQUIRES_APPROVAL | Security | No reconciliation identity may be deployed. |
| New Arabic/English discrepancy message keys | REQUIRES_APPROVAL | Product/Localization + Security | Enabled rules must not ship without bundle parity tests. |

## 9. Bilingual contract

The Rule Set uses language-independent IDs and codes, for example `GL-001` and `GL_UNBALANCED_POSTED_ENTRY`. Codes, table values, status values, accounting sides, currency codes, account IDs, operation IDs, and audit event types must remain unchanged by locale.

Every **enabled** rule must have:

- an English description in `messages_en.properties`;
- an Arabic description in `messages_ar.properties`;
- identical message-key coverage in both bundles;
- identical counts/codes/evidence under `en`, `ar`, and `ar-EG`;
- English LTR presentation requirements for future interfaces; and
- Arabic RTL presentation requirements for future interfaces.

The existing localization contract supports `en`, `ar`, regional Arabic matching such as `ar-EG`, deterministic English fallback, and safe code fallback for a missing key. This task does not modify that implementation. Missing translations must be treated as a release/test failure for enabled discrepancy descriptions even though the runtime code fallback remains a safety net.

Dates/timestamps must be stored and compared in UTC/ISO-compatible form. Localized display may be added separately. Monetary calculations remain decimal and locale-independent; output must carry an explicit currency code and a machine-readable decimal value.

## 10. Test and acceptance criteria for Rule Set v1

### 10.1 Deterministic rule acceptance

For every frozen rule, the implementation must demonstrate:

1. Valid records produce no false-positive definitive finding.
2. A deliberately injected inconsistency produces the specified stable code, expected severity, classification, and source evidence.
3. The report does not repair, normalize, reverse, capture, release, expire, or transition the injected records.
4. Evidence identifies both sides of each comparison and the run/snapshot/rule-set version.
5. Missing policies, unsupported source types, legacy ambiguity, and timestamp ambiguity are excluded or returned as approved manual review—not silently classified as definitive.

### 10.2 Read-only tests

In a disposable PostgreSQL environment:

- the reconciliation database role must fail `INSERT`, `UPDATE`, `DELETE`, `TRUNCATE`, DDL, and mutation-function execution on source financial tables;
- before/after counts and checksums for GL, movements, reservations, operations, audit, workflow, identity, and privacy tables must match;
- no financial sequence or trigger state may change;
- an interrupted query must not leave a partial financial mutation; and
- only an explicitly approved separate operational writer may persist run metadata.

### 10.3 Snapshot and concurrency tests

- A run started before a later committed posting must not include the later posting or report it inconsistently.
- An uncommitted posting/capture must not be reported as a committed missing counterpart.
- The same snapshot and rule-set must produce the same findings.
- A later run must receive a new run ID and may see later committed activity.
- Reservation expiry/release/capture boundary behavior must be tested only after the clock policy is approved.
- Timeout, connection loss, and incomplete pagination must prevent a clean result.

### 10.4 Bilingual and access tests

- `en`, `ar`, and `ar-EG` return identical codes, counts, raw financial values, and evidence IDs.
- Descriptions and severity labels resolve through the existing message source.
- Missing/unsupported locale behavior is deterministic and defaults safely to English.
- Unauthorized users cannot run or view reports outside their explicit permission.
- Detailed evidence applies privacy classification, masking, and minimum-necessary access.

### 10.5 Performance tests

Before any production consideration, measure representative volumes for entries, lines, movements, reservations, operations, and audit events. Every rule must have an `EXPLAIN (ANALYZE, BUFFERS)` review in a non-production environment, bounded query time, stable pagination, maximum report size, and a defined incomplete-result behavior. Passing a performance test does not establish production readiness.

## 11. Scope exclusions

This Rule Set v1 record does not authorize or include:

- reconciliation engine code;
- REST/API/UI/mobile implementation;
- database migrations, indexes, tables, triggers, or grants;
- automatic repair or financial adjustment;
- reversal creation;
- reservation capture, release, or expiry;
- operation retries, recovery, or state transitions;
- domestic transfers, payments, loans, cards, settlement, or external-bank integration;
- regulatory compliance claims;
- legal retention periods;
- production database access; or
- external financial services.

## 12. Final disposition

### Evidence status

- Existing GL posting/reversal controls: **VERIFIED** for covered local paths.
- Existing subsidiary-ledger linkage controls: **VERIFIED** for supported posting/reversal paths; historical independent scan **NOT_IMPLEMENTED**.
- Existing reservation capture controls: **VERIFIED** for the current capture contract.
- Existing transaction state/recovery constraints: **VERIFIED** for V17/V18-supported states.
- Independent reconciliation engine/report: **NOT_IMPLEMENTED**.
- Read-only role/grants and run audit: **NOT_IMPLEMENTED**.
- One-snapshot report execution: **UNVERIFIED** until implemented and tested.
- Retention/legal/compliance requirements: **UNVERIFIED**.

### Approval status

The deterministic rules listed in Section 5 are **APPROVED for specification freeze only**. No domain approval is claimed. Rules and policies listed in Sections 6 and 8 are `REQUIRES_APPROVAL`, `BLOCKED`, or `UNVERIFIED` and are excluded from definitive v1 implementation until resolved.

### Git state after the task

The only intended new file is:

```text
?? FINANCIAL_RECONCILIATION_RULESET_V1_APPROVAL.md
```

All prior tracked modifications and untracked artifacts remain preserved. No source file or migration was changed.

`git diff --check` must pass before this record is accepted as complete.

## 13. Exactly one next step

**Obtain explicit written accounting, operations, security, privacy, and compliance decisions for the outstanding items in Section 8, then record Rule Set v1 as approved or rejected by each domain before implementing any reconciliation-engine code.**
