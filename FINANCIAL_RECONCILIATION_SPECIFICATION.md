# Financial Reconciliation Specification

**Project:** Enterprise Finance Platform
**Task:** Prompt 007 — Financial Reconciliation Specification and Approval
**Status:** Specification only — implementation not started
**Date:** 2026-10-24
**Required product languages:** English (`en`) and Arabic (`ar`, including `ar-EG`)
**Financial scope:** General Ledger, customer-account subsidiary ledger, reservations, and financial-operation records
**Production access:** none
**External financial services:** none
**Historical migrations:** V1–V18 are reference-only and must not be modified by this specification task

> This document is implementation-ready design, not an implementation. It does not authorize domestic transfers, payments, automatic repairs, or production deployment.

## 1. Executive summary

The repository already provides strong synchronous integrity guards for the supported local posting paths. General-ledger posting is balanced and currency-policy aware; customer-account movements are linked to posted customer-account entries through a `BEFORE_COMMIT` listener and PostgreSQL triggers; reservation capture requires an exact posted customer-account debit; and the Transaction Engine stores operation-to-ledger and operation-to-reservation references under guarded state transitions.

The repository does **not** currently contain an independent reconciliation command, scheduled job, report, discrepancy store, reconciliation-run identifier, or read-only reporting API. The current controls fail closed during individual operations; they do not provide an independent historical scan that can identify divergence, prove a clean period, or retain evidence of a finding without changing financial data.

This specification defines a future independent, read-only reconciliation report. The report must:

1. Read one approved, consistent database snapshot.
2. Never modify financial, reservation, operation, audit, workflow, identity, or privacy records.
3. Reconcile posted GL entries and lines, customer-account movements, reservation states, and financial-operation relationships.
4. Distinguish definitive integrity violations from legitimate pending/in-flight states and manual-review cases.
5. Emit stable language-independent discrepancy codes with Arabic and English descriptions resolved through the existing localization mechanism.
6. Produce repeatable, traceable evidence with bounded query execution and sensitive-data minimization.
7. Require separate approvals for accounting policy, operations, security, privacy, and compliance before implementation.

**Recommendation:** approve this specification as a design baseline only. Do not implement the reconciliation engine until the approval items in Section 18 are resolved.

## 2. Repository facts and inspection record

### 2.1 Git state preserved

The repository was inspected before writing this specification:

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
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

```text
HEAD: 755ce3221b252b73dc6f2f06ae03a346bb83d90b
755ce32 2026-10-24T02:22:04+00:00 docs: add project status and roadmap audit
```

All existing staged, unstaged, and untracked work was preserved. The only intended new artifact for this task is this specification.

### 2.2 Existing status legend

This specification uses the project’s existing evidence labels:

- **VERIFIED:** implementation and tests provide direct evidence for the stated fact or invariant.
- **PARTIAL:** some evidence exists, but a material scenario or boundary is not directly covered.
- **NOT_IMPLEMENTED:** the capability is absent from the repository.
- **UNVERIFIED:** available code/tests do not establish the result safely, or an approval/policy decision is missing.

A recommendation is marked **DESIGN RECOMMENDATION** and must not be read as an existing repository fact.

### 2.3 Reports and code inspected

Previous reports:

- `FINANCIAL_CORE_INTEGRITY_REVIEW.md`
- `FINANCIAL_CORE_REMEDIATION_REPORT.md`
- `FINANCIAL_RECONCILIATION_REVIEW.md`
- `BILINGUAL_LOCALIZATION_REPORT.md`

Core implementation:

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

Reference migrations inspected without modification:

- V1–V12 for platform, identity, customer, KYC, workflow, privacy, and audit dependencies.
- `V13__create_ledger_accounting_core.sql`
- `V14__guard_finite_ledger_amounts.sql`
- `V15__create_customer_accounts_module.sql`
- `V16__create_account_balance_reservations.sql`
- `V17__create_transaction_engine.sql`
- `V18__guard_transaction_recovery_request_equivalence.sql`

Existing tests relevant to future acceptance:

- `src/test/java/com/example/platform/LedgerAccountingIntegrationTests.java`
- `src/test/java/com/example/platform/CustomerAccountIntegrationTests.java`
- `src/test/java/com/example/platform/CustomerAccountBalanceIntegrationTests.java`
- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
- `src/test/java/com/example/platform/AuditEventIntegrationTests.java`
- `src/test/java/com/example/platform/LocalizationIntegrationTests.java`
- `src/test/java/com/example/platform/ApiErrorHandlingIntegrationTests.java`

## 3. Existing database entities and relationships

The following is a repository-derived map. It describes existing tables and constraints; it does not authorize changing them.

### 3.1 Identity, privacy, workflow, and audit dependencies

| Entity | Existing role | Reconciliation relevance |
|---|---|---|
| `identity_users`, roles, permissions, and join tables | Identity and authorization | Determines who may run/view/review a report in the future. |
| `privacy_data_categories` and `privacy_retention_policies` | Data classification and retention governance | `AUDIT_EVENT` is used by the existing audit query privacy check; future reconciliation data classification must be approved. |
| `workflow_policies`, `workflow_requests`, `workflow_request_steps` | Approval and state-separation workflow | Existing account activation, closure, policy changes, and other approvals are evidence context, not financial posting records. |
| `audit_events` | Append-only central audit event history | Provides evidence of posting, linking, reservation, operation, workflow, and privacy actions. It is not itself a ledger. |

Relevant existing audit events include `LEDGER.ENTRY_CREATED`, `LEDGER.ENTRY_POSTED`, `LEDGER.ENTRY_REVERSED`, `ACCOUNT.LEDGER_MOVEMENT_LINKED`, `ACCOUNT.LEDGER_REVERSAL_LINKED`, `BALANCE.RESERVATION_CREATED`, `BALANCE.RESERVATION_RELEASED`, `BALANCE.RESERVATION_CAPTURED`, `BALANCE.RESERVATION_EXPIRED`, transaction-operation state events, workflow events, and privacy events. Exact event presence is path-dependent and must be treated as evidence rather than as a substitute for relational linkage.

### 3.2 General Ledger entities

#### `ledger_currency_policies`

- Primary key: `currency_code`.
- Defines `fraction_digits` and `rounding_mode`.
- Currency codes are three uppercase letters.
- Policy rows are guarded against mutation/deletion.

#### `ledger_accounts`

- Primary key: `account_id`.
- Unique business key: `account_code`.
- Optional `parent_account_id` self-reference with restricted deletion.
- Contains account type, active flag, English/Arabic names.
- Posting is intended for active leaf accounts; parent accounts are not postable.

#### `ledger_journal_entries`

- Primary key: `entry_id`.
- Unique reference: `reference` (`LJ-` sequence).
- States: `DRAFT`, `POSTED`, `REVERSED`.
- References `ledger_currency_policies`, creator user, and optionally `reversal_of_entry_id`.
- Contains `source_code`, `source_id`, `correlation_id`, `reason_code`, posting metadata, and timestamps.
- `reversal_of_entry_id` is unique, so one original entry has at most one direct reversal under the current schema.

#### `ledger_journal_lines`

- Primary key: `line_id`.
- References the parent entry and its currency through the composite relationship.
- Contains `line_number`, `account_id`, `currency_code`, `side`, `amount`, and optional reason code.
- Lines are mutable only while their parent is `DRAFT`.

#### `ledger_idempotency_requests`

- Primary key: hashed idempotency key.
- Stores request hash and optional unique `entry_id`.
- Used to identify duplicate or conflicting posting requests.

### 3.3 Customer-account subsidiary-ledger entities

#### `customer_account_ledger_mappings`

- Composite identity by account type and currency.
- References the configured GL control account and configuring user.
- Mapping history is append-only under existing guards.

#### `customer_accounts`

- Primary key: `account_id`.
- Unique account number.
- References customer profile, currency policy, control account, opening workflow, last workflow request, and creator.
- States: `PENDING_ACTIVATION`, `ACTIVE`, `FROZEN`, `CLOSED`.
- Account identity and mapping fields are immutable except for approved status transitions.

#### `customer_account_ledger_movements`

- Primary key: `movement_id`.
- Unique `ledger_entry_id`.
- References customer account, GL entry, and optionally `reversal_of_movement_id`.
- Contains currency, side, amount, and creation time.
- Append-only; update, delete, and truncate are rejected.
- Existing trigger requires a posted/reversed compatible entry, account base currency, exactly one control-account line, and valid normal/reversal linkage.

#### Existing derived view

`customer_account_accounting_balances` sums subsidiary movements by account and currency, treating credits as positive and debits as negative.

### 3.4 Reservation and available-funds entities

#### `customer_account_balance_policy_versions` and `customer_account_balance_policy_heads`

- Store versioned account balance/overdraft policy and current head.
- Policy changes use workflow approval rules.

#### `customer_account_balance_reservations`

- Primary key: `reservation_id`.
- References customer account, currency, creator, and optionally captured ledger entry.
- States: `ACTIVE`, `RELEASED`, `CAPTURED`, `EXPIRED`.
- Contains amount, reason, source type/ID, expiration, release/capture/expiry timestamps, and `capture_ledger_entry_id`.
- `capture_ledger_entry_id` is unique.
- Existing triggers enforce legal terminal transitions and exact capture against one posted customer-account debit.

#### `customer_account_balance_idempotency`

- Stores hashed reserve/release/capture request keys and request hashes.
- Links completed operations to a reservation under immutable guards.

### 3.5 Financial-operation entities

#### `transaction_engine_operations`

- Primary key: `operation_id`.
- States: `INITIATED`, `PROCESSING`, `COMPLETED`, `FAILED`, `REVERSED`.
- Contains operation/source/reference identity, optional `recovery_of_operation_id`, customer account, amount/currency, `requires_available_funds`, request fingerprint, idempotency/request hashes, attempt count, timestamps, and result/failure fields.
- Optional `ledger_entry_id`, `reservation_id`, and `reversal_entry_id` link financial effects.
- Existing checks prevent financial-effect references on nonterminal states, require a reservation when available funds are required for completion, and enforce state-dependent timestamps/codes.
- A unique partial index allows at most one recovery linked to a failed parent.

#### V18 recovery equivalence guard

V18 aligns database recovery equivalence with Java by comparing the request-equivalence fields, including NULL-safe reference values and `requires_available_funds`. The future report must validate relationship consistency; it must not invent recovery/reversal states that the current model does not support.

### 3.6 Relationship graph

The core reconciliation graph is:

```text
ledger_currency_policies
        |
ledger_accounts <---- customer_account_ledger_mappings
        |                         |
ledger_journal_entries ---- customer_accounts
        |                         |
ledger_journal_lines ---- customer_account_ledger_movements
        |                         |
        +---- ledger_entry_id <---+---- capture_ledger_entry_id
                                      |
customer_account_balance_reservations
                                      |
transaction_engine_operations ---- ledger_entry_id / reservation_id / reversal_entry_id
```

The actual implementation must use foreign keys and exact join predicates, not only matching business labels.

## 4. Reconciliation run contract

### 4.1 Run identity

Each report execution must have a generated `reconciliation_run_id` (UUID or equivalent opaque identifier) and record:

- requested start/end period, if any;
- effective snapshot start timestamp as observed by the database;
- snapshot identifier or exported-snapshot metadata, if used;
- requested locale and resolved locale;
- runner identity;
- execution mode: `MANUAL` or `SCHEDULED`;
- schema/application version;
- query rule-set version;
- start/end timestamps;
- final status: `COMPLETED`, `COMPLETED_WITH_FINDINGS`, `FAILED`, or `CANCELLED`;
- summary counters; and
- error classification without secrets or raw SQL credentials.

The run metadata must be stored in a dedicated future reporting store only after approval. It must not be inserted into financial tables. If no persistence is approved, the run identifier and manifest must be returned/exported and auditable through a separate operational mechanism.

### 4.2 Reporting period and cutoff

A run must accept an explicit UTC reporting interval `[period_start, period_end)` and a separately recorded snapshot cutoff. The effective report includes only rows visible in the selected database snapshot and whose relevant event time falls within the requested interval.

The implementation must document which timestamp is authoritative for each rule:

- GL posting: `posted_at`.
- GL creation: `created_at` only for draft/pending evidence.
- Movement: `created_at` as supporting evidence; its source entry’s `posted_at` is authoritative for posted financial effect.
- Reservation: state transition timestamps (`created_at`, `released_at`, `captured_at`, `expired_at`).
- Operation: `created_at`, `completed_at`, `failed_at`, `reversed_at`.
- Audit: `occurred_at`.

If a record crosses the cutoff or has a missing required timestamp, the result must be `MANUAL_REVIEW` rather than a definitive integrity failure unless the rule is independently conclusive.

### 4.3 Repeatability and duplicate runs

Two runs with the same rule-set version, period, snapshot identity, and source database state must produce the same discrepancy codes and evidence keys. Rerunning after new committed activity must produce a new run ID and must not overwrite the prior result.

A duplicate request may be deduplicated only at the operational run-request layer. It must never reuse a financial idempotency key and must not suppress a deliberately requested independent snapshot.

## 5. Rule catalogue

Each rule below defines the future report’s expected outcome. `DEFINITIVE` means the relational evidence proves the discrepancy within the snapshot. `MANUAL_REVIEW` means the report must surface evidence but must not classify the record as a confirmed integrity violation automatically.

### GL rules

#### GL-001 — Posted entry is balanced

- **Status of existing control:** VERIFIED for posting paths.
- **Rule:** For every `POSTED` or `REVERSED` entry in scope, sum debit lines and credit lines by the entry currency at the configured fraction digits. Require equal positive totals and at least two lines.
- **Failure:** `GL_UNBALANCED_POSTED_ENTRY`.
- **Classification:** DEFINITIVE.
- **Evidence:** entry ID/reference/status/currency/posted time; debit total; credit total; line IDs, sides, amounts, and account IDs.
- **Do not report:** `DRAFT` entries as posted-balance failures; classify eligible drafts as pending evidence.

#### GL-002 — Entry/line currency and precision agree

- **Status of existing control:** VERIFIED for current posting paths.
- **Rule:** Every line currency equals entry currency and every amount equals the configured currency rounding/scale rule.
- **Failure:** `GL_CURRENCY_OR_PRECISION_MISMATCH`.
- **Classification:** DEFINITIVE when the policy row exists; `MANUAL_REVIEW` if no policy exists because the expected scale is unknown.
- **Evidence:** entry, policy, line IDs, raw amount, expected scale, and normalized comparison.

#### GL-003 — Posted lines use valid active leaf accounts

- **Status of existing control:** VERIFIED at posting; independent historical scan NOT_IMPLEMENTED.
- **Rule:** Every posted line references an existing active leaf account at posting/effective time, subject to the approved historical interpretation of later account deactivation.
- **Failure:** `GL_INVALID_POSTING_ACCOUNT`.
- **Classification:** DEFINITIVE for missing account or parent account; `MANUAL_REVIEW` for later deactivation if historical policy is not approved.
- **Evidence:** entry, line, account, account status, parent, and relevant timestamps.

#### GL-004 — Reversal is exact and linked

- **Status of existing control:** VERIFIED for supported reversal paths.
- **Rule:** Each reversal has one original posted entry in the same currency; `reversal_of_entry_id` is reciprocal in the expected direction; lines match by line number/account/currency/amount with opposite sides; an original has no more than one direct reversal.
- **Failure:** `GL_REVERSAL_LINK_OR_INVERSION_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** original/reversal entries, line-pair evidence, statuses, links, and timestamps.
- **Unsupported behavior:** Do not infer recovery from a reversal link or allow recovery-versus-reversal semantics not present in the current model.

#### GL-005 — Posting references are unique and coherent

- **Status of existing control:** PARTIAL for independent scanning.
- **Rule:** Detect duplicate business references, duplicate source identity where the source contract requires uniqueness, impossible source/status combinations, and entries whose idempotency evidence points to a missing or different entry.
- **Failure:** `GL_DUPLICATE_OR_INCOHERENT_POSTING_REFERENCE`.
- **Classification:** DEFINITIVE for violated database uniqueness or impossible foreign-key relationship; `MANUAL_REVIEW` for source-level duplicate policy not formally defined.
- **Evidence:** all conflicting entry IDs/references, source fields, idempotency rows, and correlation IDs.

### Subsidiary-ledger rules

#### SUBLEDGER-001 — Movement has exactly one valid source entry

- **Status of existing control:** VERIFIED for insert paths; historical scan NOT_IMPLEMENTED.
- **Rule:** Every movement joins to exactly one existing posted/reversal entry through `ledger_entry_id`, and the source entry is not missing or draft.
- **Failure:** `SUBLEDGER_ORPHAN_MOVEMENT`.
- **Classification:** DEFINITIVE.
- **Evidence:** movement ID, entry ID, entry status, and foreign-key state.

#### SUBLEDGER-002 — Movement agrees with customer account and control mapping

- **Status of existing control:** VERIFIED for current posting/reversal paths; broader evidence PARTIAL.
- **Rule:** Movement account exists; movement currency equals account base currency; source entry source code/source ID identify the same account for normal posting; the GL line is on the account’s configured control account.
- **Failure:** `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** movement, customer account, mapping, entry, line, and account/control IDs.

#### SUBLEDGER-003 — Movement side, amount, and currency equal the control line

- **Status of existing control:** VERIFIED in tested posting/reversal paths.
- **Rule:** Exactly one control-account line is present for the movement’s source entry and its side, amount, and currency equal the movement.
- **Failure:** `SUBLEDGER_LINE_VALUE_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** movement values, matching-line count, all candidate control lines, and configured currency policy.

#### SUBLEDGER-004 — Reversal movement points to the correct original movement

- **Status of existing control:** VERIFIED for supported reversals.
- **Rule:** A reversal movement has one original movement; both use the same account/currency/amount; sides are opposite; the reversal GL entry points to the original GL entry and has `LEDGER_REVERSAL` source semantics.
- **Failure:** `SUBLEDGER_REVERSAL_LINK_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** original/reversal movement and entry IDs, line pairs, sides, amounts, currencies, and links.

#### SUBLEDGER-005 — Every eligible customer-account GL effect has one movement

- **Status of existing control:** PARTIAL; synchronous listener exists, independent historical scan does not.
- **Rule:** For every posted non-reversal `CUSTOMER_ACCOUNT` entry whose source account and control line satisfy the customer-account contract, exactly one movement exists. For a customer-account reversal with an original movement, exactly one reversal movement exists.
- **Failure:** `SUBLEDGER_MISSING_MOVEMENT` or `SUBLEDGER_DUPLICATE_MOVEMENT`.
- **Classification:** DEFINITIVE for a committed posted entry in the snapshot.
- **Evidence:** entry, control line, account, movement count, and related audit events.

#### SUBLEDGER-006 — Aggregate subsidiary balance equals mapped GL control balance

- **Status of existing control:** VERIFIED synchronously; independent period scan NOT_IMPLEMENTED.
- **Rule:** For each control account and currency, sum eligible subsidiary movements and compare with the corresponding GL control-account balance using the same sign convention as the application.
- **Failure:** `SUBLEDGER_CONTROL_BALANCE_DIVERGENCE`.
- **Classification:** DEFINITIVE for the snapshot, but the report must list component records to avoid hiding offsetting errors.
- **Evidence:** aggregate totals, account/control mapping, currency, movement IDs, and GL line IDs.

### Reservation and available-funds rules

#### RESERVATION-001 — Reservation state and timestamps are legal

- **Status of existing control:** VERIFIED for state transitions; independent historical scan NOT_IMPLEMENTED.
- **Rule:** `ACTIVE`, `RELEASED`, `CAPTURED`, and `EXPIRED` states must satisfy the V16 timestamp/nullability rules and expiration semantics.
- **Failure:** `RESERVATION_ILLEGAL_STATE`.
- **Classification:** DEFINITIVE when the state/timestamps contradict the schema contract.
- **Important:** An `ACTIVE` reservation is not erroneous merely because it is active. It is valid when its account, amount, currency, expiry, source, and policy conditions are valid.
- **Evidence:** reservation row, account/policy, state timestamps, run cutoff, and current snapshot time.

#### RESERVATION-002 — Captured reservation has one exact posted debit

- **Status of existing control:** VERIFIED for capture paths.
- **Rule:** Every `CAPTURED` reservation has exactly one `capture_ledger_entry_id` that is a posted non-reversal customer-account debit for the same account/currency/amount and exactly one control-account line; the linked movement exists and matches the same entry.
- **Failure:** `RESERVATION_CAPTURE_POSTING_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** reservation, entry, control line, subsidiary movement, source ID, amount, currency, side, and capture audit event.

#### RESERVATION-003 — Captured reservation is not duplicated

- **Status of existing control:** PARTIAL for independent historical scan.
- **Rule:** No two reservations may claim the same capture entry; no operation may claim incompatible reservation/entry relationships; idempotency records must not point to conflicting reservations.
- **Failure:** `RESERVATION_DUPLICATE_CAPTURE_REFERENCE`.
- **Classification:** DEFINITIVE for relational duplicates; `MANUAL_REVIEW` if a legacy/business exception is approved.
- **Evidence:** all reservation IDs, capture entry, operation IDs, idempotency rows, and audit events.

#### RESERVATION-004 — Active reservation is included correctly in available-funds calculation

- **Status of existing control:** VERIFIED for current balance paths; historical reconciliation NOT_IMPLEMENTED.
- **Rule:** Recalculate book/accounting balance from eligible movements, active non-expired holds, and approved overdraft policy. Do not count `RELEASED`, `CAPTURED`, or `EXPIRED` reservations as active holds.
- **Failure:** `RESERVATION_AVAILABLE_BALANCE_DIVERGENCE`.
- **Classification:** DEFINITIVE when policy and timestamp semantics are known; `MANUAL_REVIEW` at an exact expiry boundary without an approved clock policy.
- **Evidence:** account, policy version/head, movement totals, reservation state/expiry rows, calculated values, and application-equivalent sign convention.

#### RESERVATION-005 — Reservation source is traceable

- **Status of existing control:** PARTIAL.
- **Rule:** Every reservation has a valid source type and source ID under the source contract. For `TRANSACTION_ENGINE`, the source ID must identify an existing compatible operation; for other source types, the corresponding product contract must be approved before a definitive rule is enabled.
- **Failure:** `RESERVATION_SOURCE_NOT_TRACEABLE`.
- **Classification:** DEFINITIVE for `TRANSACTION_ENGINE` missing/incompatible source; `MANUAL_REVIEW` for unsupported future source types.
- **Evidence:** reservation, source record, operation fields, and policy/rule-set version.

### Financial-operation rules

#### OPERATION-001 — Operation state fields are coherent

- **Status of existing control:** VERIFIED by V17 guards for supported transitions.
- **Rule:** State, timestamps, result/failure/reversal codes, attempt count, and effect references satisfy the state contract.
- **Failure:** `OPERATION_STATE_FIELD_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** complete operation row and referenced records.

#### OPERATION-002 — Completed operation has exactly the required effects

- **Status of existing control:** VERIFIED for transaction-engine execution paths; independent scan NOT_IMPLEMENTED.
- **Rule:** A `COMPLETED` operation has a valid posted customer-account ledger entry and, when `requires_available_funds=true`, a captured reservation linked to the exact operation, entry, account, amount, and currency. The entry must have the corresponding subsidiary movement.
- **Failure:** `OPERATION_FINANCIAL_EFFECT_MISMATCH`.
- **Classification:** DEFINITIVE.
- **Evidence:** operation, entry, lines, movement, reservation, and audit state events.

#### OPERATION-003 — Failed or rolled-back operation has no committed financial effect

- **Status of existing control:** VERIFIED for tested local rollback paths; crash/restart behavior PARTIAL.
- **Rule:** A `FAILED` operation has no committed ledger/reservation/movement effect unless an explicitly approved future model says otherwise. Failure audit/state evidence may remain.
- **Failure:** `OPERATION_FAILED_WITH_FINANCIAL_EFFECT`.
- **Classification:** DEFINITIVE for a committed failed operation under the current V17 contract.
- **Evidence:** operation references, joined ledger/movement/reservation rows, audit state events, and failure code.

#### OPERATION-004 — Recovery relationship is equivalent and unique

- **Status of existing control:** VERIFIED for V18 request equivalence and unique recovery linkage; broader scan PARTIAL.
- **Rule:** A recovery references one `FAILED` parent; request-equivalence fields match according to Java/V18 semantics, including NULL-safe references and `requires_available_funds`; at most one recovery is linked to a failed parent.
- **Failure:** `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH`.
- **Classification:** DEFINITIVE for violated V18/schema relationships.
- **Evidence:** parent/recovery rows, all equivalence fields, request hashes, recovery link, and status history.

#### OPERATION-005 — Reversal relationship is coherent

- **Status of existing control:** VERIFIED for supported completed-operation reversals.
- **Rule:** A `REVERSED` operation has one reversal entry; the original operation is completed; the reversal entry links to the original ledger entry; reversal movement/ledger rules hold; no recovery is inferred from this relationship.
- **Failure:** `OPERATION_REVERSAL_LINK_MISMATCH`.
- **Classification:** DEFINITIVE for current supported states; `MANUAL_REVIEW` for any data attempting an unsupported cross-state combination.
- **Evidence:** operation, original/reversal entries, movements, reservation status, and audit events.

#### OPERATION-006 — Idempotency and effect references are unique

- **Status of existing control:** PARTIAL for independent historical scanning.
- **Rule:** A hashed idempotency key maps to one request hash and one operation; duplicate references to ledger/reservation effects are compatible with the operation and do not imply two committed effects.
- **Failure:** `OPERATION_IDEMPOTENCY_OR_EFFECT_DUPLICATE`.
- **Classification:** DEFINITIVE for database uniqueness violations; `MANUAL_REVIEW` for source-level duplicate semantics not formally approved.
- **Evidence:** operation, idempotency hash/request hash, effect IDs, and related audit events.

## 6. Discrepancy result contract

### 6.1 Common fields

Every finding must contain:

- `reconciliation_run_id`.
- Stable `discrepancy_code`.
- `severity`.
- `classification`: `DEFINITIVE` or `MANUAL_REVIEW`.
- `status`: `OPEN`, `ACKNOWLEDGED`, `UNDER_INVESTIGATION`, `APPROVED_EXCEPTION`, `REMEDIATION_PENDING`, `RESOLVED`, or `REJECTED` only if a separately approved workflow exists.
- `locale` used for description rendering.
- English and Arabic description keys, resolved through the existing message source.
- `domain`: `GL`, `SUBLEDGER`, `RESERVATION`, or `OPERATION`.
- `primary_record_type` and opaque primary record ID.
- Evidence references: table, primary key, and selected columns only.
- Rule-set version and snapshot/cutoff metadata.
- Detection timestamp.
- Required reviewer role.
- Whether accounting approval is required.
- Redaction/minimization marker.

Raw SQL, database credentials, authentication tokens, KYC documents, document contents, passwords, and unnecessary personal data must never appear in a finding.

### 6.2 Severity model

- **CRITICAL:** evidence suggests a committed financial effect is missing its required counterpart, creates an unbounded/incorrect financial position, or breaks a core double-entry/reversal invariant.
- **HIGH:** a committed cross-module relationship is inconsistent, such as a captured hold without an exact posted debit or a posted customer-account entry without its required movement.
- **MEDIUM:** a traceability, idempotency, timestamp, policy, or state issue that may not yet prove an incorrect balance.
- **LOW:** non-financial metadata inconsistency, incomplete audit evidence, or operational/reporting quality issue that does not change a calculated balance.

Severity must be approved by accounting and operations; it must not be inferred solely from HTTP status or exception class.

### 6.3 Bilingual code catalogue

Stable codes are language-independent. The descriptions below are the required initial English/Arabic product text; implementation must place them in the existing `messages_en.properties` and `messages_ar.properties` mechanism rather than hardcoding them into financial logic.

| Code | Severity | English description | الوصف العربي | Default classification | Reviewer / approval |
|---|---|---|---|---|---|
| `GL_UNBALANCED_POSTED_ENTRY` | CRITICAL | Posted ledger entry has unequal debit and credit totals. | قيد دفتر الأستاذ المنشور لا يتساوى فيه إجمالي المدين والدائن. | Definitive | Accounting reviewer; accounting approval required. |
| `GL_CURRENCY_OR_PRECISION_MISMATCH` | HIGH | Ledger entry or line violates the approved currency or precision rule. | يخالف القيد أو أحد سطوره قاعدة العملة أو الدقة المعتمدة. | Definitive/manual if policy missing | Accounting reviewer; accounting approval required. |
| `GL_INVALID_POSTING_ACCOUNT` | HIGH | Posted line references a missing, inactive, or non-postable account. | يشير السطر المنشور إلى حساب مفقود أو غير نشط أو غير قابل للترحيل. | Definitive/manual for historical status | Accounting reviewer; accounting approval required. |
| `GL_REVERSAL_LINK_OR_INVERSION_MISMATCH` | CRITICAL | Reversal is missing, incorrectly linked, or does not invert the original entry. | العكس مفقود أو مرتبط بشكل خاطئ أو لا يعكس القيد الأصلي. | Definitive | Accounting reviewer; accounting approval required. |
| `GL_DUPLICATE_OR_INCOHERENT_POSTING_REFERENCE` | HIGH | Posting references or idempotency evidence are duplicated or inconsistent. | مراجع الترحيل أو أدلة منع التكرار مكررة أو غير متسقة. | Definitive/manual by source policy | Accounting and operations reviewers; approval required. |
| `SUBLEDGER_ORPHAN_MOVEMENT` | HIGH | Subsidiary-ledger movement has no valid source ledger entry. | حركة دفتر الحسابات الفرعي لا تملك قيد دفتر أستاذ مصدرًا صالحًا. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH` | CRITICAL | Subsidiary movement does not match the customer account or GL control mapping. | لا تتطابق حركة الدفتر الفرعي مع حساب العميل أو ربط حساب الأستاذ العام. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_LINE_VALUE_MISMATCH` | CRITICAL | Subsidiary movement differs from the corresponding GL line in side, amount, or currency. | تختلف حركة الدفتر الفرعي عن سطر الأستاذ العام في الاتجاه أو المبلغ أو العملة. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_REVERSAL_LINK_MISMATCH` | CRITICAL | Subsidiary reversal does not correctly link and invert the original movement. | لا يرتبط عكس الدفتر الفرعي بالحركة الأصلية أو لا يعكسها بشكل صحيح. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_MISSING_MOVEMENT` | HIGH | Eligible posted customer-account GL effect has no subsidiary movement. | يوجد أثر منشور مؤهل لحساب عميل دون حركة مقابلة في الدفتر الفرعي. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_DUPLICATE_MOVEMENT` | HIGH | One eligible GL effect has multiple subsidiary movements. | يوجد أكثر من حركة دفتر فرعي لأثر واحد مؤهل في الأستاذ العام. | Definitive | Accounting reviewer; accounting approval required. |
| `SUBLEDGER_CONTROL_BALANCE_DIVERGENCE` | CRITICAL | Customer-account subsidiary totals differ from the mapped GL control-account total. | تختلف إجماليات دفتر الحسابات الفرعي عن إجمالي حساب التحكم المقابل في الأستاذ العام. | Definitive | Accounting reviewer; accounting approval required. |
| `RESERVATION_ILLEGAL_STATE` | HIGH | Reservation state or timestamps violate the approved lifecycle rules. | تخالف حالة الحجز أو طوابعه الزمنية قواعد دورة الحياة المعتمدة. | Definitive | Operations reviewer; accounting approval if balance affected. |
| `RESERVATION_CAPTURE_POSTING_MISMATCH` | CRITICAL | Captured reservation lacks one exact posted customer-account debit. | لا يقابل الحجز الملتقط قيد مدين منشور ومطابق لحساب العميل. | Definitive | Accounting and operations reviewers; accounting approval required. |
| `RESERVATION_DUPLICATE_CAPTURE_REFERENCE` | HIGH | More than one reservation or operation claims the same capture effect. | يطالب أكثر من حجز أو عملية بأثر الالتقاط نفسه. | Definitive | Operations reviewer; accounting approval if balance affected. |
| `RESERVATION_AVAILABLE_BALANCE_DIVERGENCE` | HIGH | Reservation totals do not agree with the calculated available balance. | لا تتفق إجماليات الحجوزات مع الرصيد المتاح المحسوب. | Definitive/manual at clock boundary | Accounting and operations reviewers; approval required. |
| `RESERVATION_SOURCE_NOT_TRACEABLE` | MEDIUM | Reservation source cannot be traced to a compatible source record. | يتعذر تتبع مصدر الحجز إلى سجل مصدر متوافق. | Definitive/manual by source type | Operations reviewer; approval depends on balance impact. |
| `OPERATION_STATE_FIELD_MISMATCH` | HIGH | Financial-operation state, timestamps, or codes are inconsistent. | حالة العملية المالية أو طوابعها الزمنية أو أكوادها غير متسقة. | Definitive | Operations reviewer; accounting approval if effect exists. |
| `OPERATION_FINANCIAL_EFFECT_MISMATCH` | CRITICAL | Completed operation does not have the required matching financial effects. | لا تملك العملية المكتملة الآثار المالية المطابقة المطلوبة. | Definitive | Accounting and operations reviewers; accounting approval required. |
| `OPERATION_FAILED_WITH_FINANCIAL_EFFECT` | CRITICAL | Failed operation retains a committed financial effect under the current contract. | تحتفظ عملية فاشلة بأثر مالي ملتزم به خلافًا للعقد الحالي. | Definitive | Accounting and operations reviewers; accounting approval required. |
| `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH` | HIGH | Recovery relationship or request equivalence is invalid. | علاقة الاستعادة أو تكافؤ الطلب غير صالح. | Definitive | Operations reviewer; accounting approval if effect exists. |
| `OPERATION_REVERSAL_LINK_MISMATCH` | CRITICAL | Reversed operation does not match its ledger reversal relationship. | لا تتطابق العملية المعكوسة مع علاقة عكس القيد الخاصة بها. | Definitive/manual for unsupported state | Accounting reviewer; accounting approval required. |
| `OPERATION_IDEMPOTENCY_OR_EFFECT_DUPLICATE` | HIGH | Idempotency or financial-effect references are duplicated or incompatible. | مراجع منع التكرار أو الآثار المالية مكررة أو غير متوافقة. | Definitive/manual by source policy | Operations reviewer; accounting approval if effect exists. |
| `RECONCILIATION_IN_FLIGHT_ACTIVITY` | LOW | Related activity was in progress at the snapshot cutoff and is not classified as a confirmed discrepancy. | كان النشاط المرتبط قيد التنفيذ عند حد اللقطة ولا يصنف كمخالفة مؤكدة. | Manual review / informational | Operations reviewer; no accounting approval unless later confirmed. |
| `RECONCILIATION_MISSING_POLICY_OR_TIMESTAMP` | MEDIUM | Required accounting policy or authoritative timestamp is unavailable. | تفتقد المطابقة إلى سياسة محاسبية أو طابع زمني مرجعي مطلوب. | Manual review | Accounting/operations; policy approval required. |
| `RECONCILIATION_QUERY_INCOMPLETE` | HIGH | The run could not complete a bounded rule query or evidence page. | تعذر على التشغيل إكمال استعلام قاعدة أو صفحة أدلة محددة النطاق. | Manual review | Operations and security; no repair from this result. |

The catalogue is a proposed baseline. Adding or changing a code, severity, or Arabic/English text requires versioned review and translation-key parity checks.

## 7. Read-only security design

### 7.1 Database permissions

**DESIGN RECOMMENDATION:** use a dedicated database role, for example `reconciliation_reader`, with:

- `CONNECT` to the approved reporting database only;
- `USAGE` on required schemas;
- `SELECT` on the minimum source tables/views listed in Section 3;
- no `INSERT`, `UPDATE`, `DELETE`, `TRUNCATE`, `REFERENCES`, `TRIGGER`, `CREATE`, `ALTER`, `DROP`, `EXECUTE` on financial mutation routines, or ownership privileges;
- no access to password/session secrets, raw KYC document storage, or unrelated personal data;
- a default transaction read-only setting where operationally possible;
- statement and lock timeouts; and
- a connection pool restricted to reconciliation service identity.

The role must not own any source table, sequence, function, view, or future result table. If a run manifest is persisted, use a separate writer component/table with an explicitly reviewed schema and no financial-table write capability; do not grant the reader role write access merely to record report metadata.

Database grants must be integration-tested by attempting prohibited DML in a disposable test database and confirming failure. Application-level “we only call SELECT” is insufficient.

### 7.2 Application and service permissions

- Reconciliation execution must use a dedicated authority, proposed as `reconciliation:run`.
- Summary viewing: `reconciliation:report:read:summary`.
- Detailed evidence: `reconciliation:report:read:detail` plus privacy authorization for the relevant classification.
- Review/assignment: `reconciliation:findings:review`.
- Future repair approval: `reconciliation:repair:approve`.
- Future repair execution: a separate `reconciliation:repair:execute`, never implied by run or review permission.

The existing `audit:events:read` and privacy policy are not sufficient by themselves to authorize reconciliation data. New authorities and privacy classification require implementation and security approval.

### 7.3 Network and data safeguards

- Allow database connectivity only to the approved database endpoint.
- Do not expose raw database URLs, credentials, SQL, or stack traces in reports.
- Use opaque IDs and masked account numbers where possible.
- Exclude raw KYC documents, document storage keys, identity credentials, MFA data, and unnecessary customer profile fields.
- Encrypt exports in transit and at rest through the approved platform mechanism.
- Apply export watermarking and access logging if detailed findings can identify customers or balances.

## 8. Snapshot and concurrency strategy

### 8.1 Required consistency model

**DESIGN RECOMMENDATION:** each reconciliation run represents one PostgreSQL consistent snapshot, not a collection of independently timed reads.

Recommended transaction start:

```sql
BEGIN;
SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY;
SET LOCAL statement_timeout = 'approved bounded value';
SET LOCAL lock_timeout = 'approved short value';
-- Capture database transaction start time and snapshot metadata.
```

`REPEATABLE READ` gives one transaction snapshot for all queries in that connection. Read-only status prevents the transaction from modifying source data, but read-only execution alone does not guarantee consistency unless all rule queries use the same transaction/snapshot.

For parallel bounded workers, the coordinator may export one snapshot and workers may import it into read-only repeatable-read transactions, subject to PostgreSQL operational testing. If snapshot export is not approved, use one bounded coordinator connection and deterministic key-range pagination.

Do not use `READ COMMITTED` across independent queries for a report claiming one consistent snapshot. Do not claim that a read-only connection alone prevents intermediate-state reporting.

### 8.2 Concurrent posting and reservation activity

A transaction committed after the reconciliation snapshot is not visible to that run. A transaction committed before the snapshot is visible consistently. The report must record the snapshot start/cutoff and state that activity after the cutoff belongs to a later run.

Uncommitted posting, movement, capture, and operation changes are invisible to the snapshot. They must not be reported as missing committed effects solely because an in-flight transaction is not visible.

The report must classify as `RECONCILIATION_IN_FLIGHT_ACTIVITY` or exclude from definitive findings when:

- an operation is `INITIATED` or `PROCESSING` and its supported model permits future effects;
- a reservation is `ACTIVE` and satisfies its lifecycle rules;
- a draft GL entry is within the report’s pending window;
- timestamps straddle the requested period/cutoff; or
- the source row is visible but a related committed event is outside the snapshot period.

A `COMPLETED`, `FAILED`, or `REVERSED` operation visible in the snapshot must be evaluated according to its committed state contract; it must not be downgraded to “in flight” merely because the report was scheduled soon after it changed.

### 8.3 Snapshot limits and interruption

- Every query must have a bounded statement timeout.
- Pagination must use stable keyset ordering, preferably `(occurred_at/created_at, primary_id)`, not unbounded offset scans for large tables.
- The run must stop safely on timeout, connection loss, snapshot invalidation, or exported-snapshot expiry and mark the run `FAILED` or `PARTIAL/INCOMPLETE` according to the approved run contract.
- An incomplete run must never be presented as a clean report.
- Resume must start a new run ID unless the implementation can prove the same snapshot and rule-set continuity; do not silently merge snapshots.

## 9. Query strategy and performance

### 9.1 Rule execution order

1. Capture run metadata and snapshot.
2. Validate rule-set version and requested period.
3. Read currency policies, account mappings, customer accounts, and approved policy heads.
4. Scan GL entries and lines by period/currency/status using existing indexes.
5. Reconcile subsidiary movements against entries and control lines.
6. Reconcile reservations and available-funds components.
7. Reconcile operations and effect references.
8. Reconcile audit evidence and identify missing/ambiguous evidence without treating audit absence alone as a financial balance failure.
9. Aggregate findings by code/severity/classification.
10. Materialize/export only minimized report evidence after all source reads complete.

### 9.2 Index and query requirements

Use existing indexes where suitable:

- ledger entry status/created and currency/posted indexes;
- reversal index;
- ledger line account/entry indexes;
- customer movement account/created and currency/account indexes;
- reservation account-active and source indexes;
- operation status/time, account/time, and ledger-entry indexes;
- audit type/time, correlation, request, and operation indexes.

Before implementation, run `EXPLAIN (ANALYZE, BUFFERS)` in a non-production performance environment for representative volumes. Add indexes only through a separately approved migration/change; this specification does not authorize one.

Define explicit operational limits before coding:

- maximum report period;
- maximum rows per evidence page;
- maximum total findings returned/exported;
- maximum query duration;
- maximum concurrent reconciliation runs;
- maximum export size; and
- maximum snapshot age.

If limits are exceeded, emit `RECONCILIATION_QUERY_INCOMPLETE` and fail closed; do not silently truncate a clean result.

## 10. Reporting and export design

### 10.1 Summary

The summary must include:

- run ID and status;
- snapshot/cutoff and period;
- source schema/rule-set version;
- locale and timezone used for presentation;
- total records scanned by domain;
- total findings;
- counts by discrepancy code;
- counts by severity;
- counts by `DEFINITIVE` vs `MANUAL_REVIEW`;
- counts by lifecycle/status classification;
- query warnings and incomplete partitions; and
- whether the result is eligible to be called “clean.”

A run is “clean” only when all in-scope rules completed successfully and no definitive or unresolved manual-review finding remains. A successful process exit alone does not mean clean.

### 10.2 Detailed evidence

Each finding must link to source records using opaque IDs and include only the columns needed to reproduce the rule result. Evidence must show both sides of a comparison, such as:

- movement value versus GL line value;
- reservation value versus capture debit;
- operation reference versus linked effect;
- original versus reversal line pair;
- subledger aggregate versus control-account aggregate.

Do not include full customer names, login IDs, raw KYC values, credentials, or free-form sensitive reason text unless an approved investigation role explicitly requests a minimized field.

### 10.3 Pagination and exports

- Summary responses may be bounded and returned as one document.
- Findings require keyset pagination with a stable order `(severity_rank, discrepancy_code, primary_record_id)` or an equivalent immutable ordering.
- Detailed export must include run ID, rule-set version, locale, generation timestamp, and page checksum or manifest.
- CSV/JSON exports must preserve stable codes and raw language-independent values; localized text is presentation metadata.
- Date/timestamp output must use ISO 8601 UTC plus a localized display field where needed.
- Monetary output must include currency code and a decimal string; never rely on locale-specific separators for machine parsing.

## 11. Scheduling, audit, alerting, and retention

### 11.1 Manual and scheduled execution

- Manual execution is required for an authorized operator with `reconciliation:run`.
- Scheduled execution is recommended after operations approval, using a dedicated scheduler identity and non-overlapping run lock.
- The scheduler must not run against production until security, operations, privacy, and compliance approvals are recorded.
- A scheduled run must not overlap the same scope/period unless duplicate-run policy explicitly permits it.

### 11.2 Proposed reconciliation audit events

These are **NOT_IMPLEMENTED proposals**, not existing events:

- `RECONCILIATION.RUN_REQUESTED`
- `RECONCILIATION.RUN_STARTED`
- `RECONCILIATION.RUN_COMPLETED`
- `RECONCILIATION.RUN_FAILED`
- `RECONCILIATION.REPORT_VIEWED`
- `RECONCILIATION.FINDING_VIEWED`
- `RECONCILIATION.FINDING_ASSIGNED`
- `RECONCILIATION.FINDING_REVIEWED`
- `RECONCILIATION.REPAIR_REQUESTED`
- `RECONCILIATION.REPAIR_APPROVED`

Execution/access/review events must use the existing append-only audit mechanism and should be standalone where no financial transaction exists. They must not imply that a finding was repaired.

### 11.3 Alerting and escalation

**DESIGN RECOMMENDATION:** alert immediately for `CRITICAL` and `HIGH` definitive findings affecting committed balances, captures, posted entries, or completed operations. Route medium/manual-review findings to the operations queue with aging thresholds approved by operations. Low findings may be batched.

Alert payloads must include run ID, discrepancy code, severity, count, masked scope, and link to the authorized report—not raw sensitive records or credentials.

Escalation must be role-based:

1. automated detection;
2. operations triage;
3. accounting investigation/approval for financial-impact findings;
4. security/privacy escalation for access or data-exposure issues; and
5. separately authorized repair workflow, if later approved.

### 11.4 Retention

No legal, regulatory, or privacy retention period is assumed here. Retention periods are **UNVERIFIED** and require compliance/privacy/legal approval.

The future design must separately define retention for:

- run manifests and summaries;
- detailed findings/evidence;
- exported files;
- audit access events;
- approvals and review decisions; and
- incomplete/failed-run metadata.

Retention deletion or anonymization must not delete or mutate source financial records and must respect active legal holds in the privacy module.

## 12. Authorization matrix

The following is a proposed least-privilege matrix. These authorities do not currently exist as reconciliation permissions and require implementation/approval.

| Capability | Proposed authority | Financial data access | Separate approval needed |
|---|---|---|---|
| Request/run a reconciliation | `reconciliation:run` | Snapshot read; no source writes | Operations + security |
| View summary | `reconciliation:report:read:summary` | Aggregates and masked scope | Operations + privacy |
| View detail | `reconciliation:report:read:detail` | Minimized evidence subject to privacy policy | Security + privacy |
| Assign/review finding | `reconciliation:findings:review` | Detailed evidence as needed | Operations + accounting for financial findings |
| Approve future repair request | `reconciliation:repair:approve` | Finding and proposed repair only | Accounting + operations + security |
| Execute future repair | `reconciliation:repair:execute` | Separate workflow, never reconciliation reader | Explicit accounting and security approval |
| View audit trail of runs | `reconciliation:audit:read` | Run/access/review audit only | Security + privacy |

Detection, investigation, approval, and repair execution must be assigned to distinct identities or mutually exclusive roles where separation-of-duties policy requires it. A user who ran a report should not automatically approve a repair based on that report.

## 13. Arabic and English requirements

The existing foundation in `BILINGUAL_LOCALIZATION_REPORT.md` is the baseline:

- `en` is supported and is the deterministic default.
- `ar` is supported.
- regional `ar-EG` resolves through the Arabic language bundle.
- unsupported locales fall back to English.
- missing message keys fall back safely to the stable code.
- stable machine-readable codes and database values remain language-independent.

Future reconciliation implementation requirements:

1. Add all discrepancy descriptions, severity labels, run statuses, and UI/API validation messages to `messages_en.properties` and `messages_ar.properties`.
2. Never store Arabic or English text in financial tables or use localized text as a join/filter key.
3. Preserve codes such as `SUBLEDGER_LINE_VALUE_MISMATCH` identically in both locales.
4. Present Arabic future interfaces in RTL and English interfaces in LTR; this is a future UI requirement and is not implemented here.
5. Format timestamps with an unambiguous ISO machine value plus localized display value; retain UTC in storage and comparison logic.
6. Format monetary amounts with explicit currency code and locale-aware display only; financial arithmetic remains decimal and language-independent.
7. Test `ar`, `ar-EG`, `en`, missing locale, and unsupported locale against the same finding set and verify codes/counts are identical.

## 14. Error handling and incomplete runs

The future report must classify failures without exposing secrets:

- `RECONCILIATION_ACCESS_DENIED`: authorization or privacy policy denied the run.
- `RECONCILIATION_SNAPSHOT_FAILED`: consistent snapshot could not be established.
- `RECONCILIATION_QUERY_TIMEOUT`: bounded query exceeded its limit.
- `RECONCILIATION_SOURCE_UNAVAILABLE`: approved database was unavailable.
- `RECONCILIATION_QUERY_INCOMPLETE`: one or more rule partitions did not complete.
- `RECONCILIATION_EXPORT_FAILED`: report export failed after source reads.

A failed or incomplete run must:

- retain a run ID if run metadata persistence is approved;
- report which rules/partitions completed;
- never claim a clean result;
- never retry mutation or invoke a repair operation;
- avoid logging passwords, SQL credentials, raw KYC, or full personal data; and
- allow a new run with a new run ID.

## 15. Testing and acceptance plan

The implementation must be tested in an isolated PostgreSQL environment with no production connection.

### 15.1 Read-only guarantee

- Database role DML attempts against every source financial table fail.
- A run leaves row counts, checksums, timestamps, balances, reservations, operations, ledger entries, movements, audit events, workflow rows, and privacy rows unchanged.
- No sequence, trigger, or audit event is changed by the report itself unless an explicitly separate operational audit writer is approved and isolated from financial tables.
- Application integration test verifies that an injected database write permission failure does not convert into a partial financial mutation.

### 15.2 Clean-data false-positive tests

Create valid fixtures covering:

- balanced multi-line GL entries in configured currencies;
- customer-account posting with one control line;
- customer-account reversal with exact opposite movement;
- active, released, captured, and expired reservations according to lifecycle rules;
- completed operation with exact ledger/reservation effects;
- failed operation with rolled-back effects and retained failure audit;
- equivalent recovery and at-most-one recovery relationship; and
- valid pending/draft/in-flight records.

Expected result: zero definitive findings; valid pending/in-flight records are not incorrectly classified as committed failures.

### 15.3 Injected inconsistency detection

In an isolated test database, inject or construct controlled inconsistencies through a privileged test fixture, not through production mutation paths, and assert the expected code/severity/evidence:

- unbalanced posted entry -> `GL_UNBALANCED_POSTED_ENTRY`;
- wrong line currency/precision -> `GL_CURRENCY_OR_PRECISION_MISMATCH`;
- missing movement -> `SUBLEDGER_MISSING_MOVEMENT`;
- duplicate movement -> `SUBLEDGER_DUPLICATE_MOVEMENT`;
- account/control mismatch -> `SUBLEDGER_ACCOUNT_MAPPING_MISMATCH`;
- side/amount mismatch -> `SUBLEDGER_LINE_VALUE_MISMATCH`;
- wrong reversal link/side -> `SUBLEDGER_REVERSAL_LINK_MISMATCH`;
- control aggregate divergence -> `SUBLEDGER_CONTROL_BALANCE_DIVERGENCE`;
- captured hold without exact debit -> `RESERVATION_CAPTURE_POSTING_MISMATCH`;
- illegal reservation timestamps -> `RESERVATION_ILLEGAL_STATE`;
- completed operation missing effect -> `OPERATION_FINANCIAL_EFFECT_MISMATCH`;
- failed operation with effect -> `OPERATION_FAILED_WITH_FINANCIAL_EFFECT`;
- invalid recovery equivalence/link -> `OPERATION_RECOVERY_LINK_OR_EQUIVALENCE_MISMATCH`;
- invalid reversal operation relationship -> `OPERATION_REVERSAL_LINK_MISMATCH`.

The test must also prove the report does not repair or normalize the injected data.

### 15.4 Snapshot/concurrency tests

- Start a reconciliation snapshot, commit a valid posting afterward, and verify the run does not report the later posting as missing or include it inconsistently.
- Start a transaction that remains uncommitted while the report runs; verify the report does not classify invisible intermediate state as a committed discrepancy.
- Exercise reservation expiry/release/capture around the cutoff with an approved database-clock test strategy.
- Verify repeatable results for the same snapshot/rule-set.
- Verify a new run sees later committed activity and has a new run ID.
- Verify timeout/interruption produces an incomplete/failed result, never a clean result.

### 15.5 Localization and access tests

- Same finding set in `en`, `ar`, and `ar-EG` has identical codes/counts/raw values.
- Descriptions and severity labels are localized through the existing message source.
- Unsupported locale falls back to English.
- Unauthorized identities cannot run, view summary, view details, review, or approve repair outside their specific authority.
- Detail access enforces privacy classification and minimizes personal data.

### 15.6 Performance tests

Before production consideration, test representative volumes and define measured limits for:

- total GL entries/lines;
- customer movements;
- reservations;
- operations;
- audit events;
- period sizes;
- concurrent report count;
- query latency and memory; and
- export size.

Every rule must have an explain plan and a bounded failure behavior. No performance result may be presented as production readiness without environment-specific approval.

## 16. Implementation dependencies

Implementation is blocked until the following are available or approved:

1. A dedicated reconciliation module/service boundary with no financial mutation dependency.
2. Database role/grants and a disposable permission-test environment.
3. Approved run metadata/result storage design that does not write financial tables.
4. Approved rule-set versioning and discrepancy code catalogue.
5. Accounting approval for sign conventions, historical account deactivation, duplicate source/reference interpretation, non-customer reversals, and severity.
6. Operations approval for scheduling, alerting, escalation, run overlap, and incomplete-run handling.
7. Security approval for authorities, separation of duties, network restrictions, exports, and audit events.
8. Privacy/compliance approval for data classification, minimization, export handling, legal holds, and retention.
9. Localization keys and parity tests for all new discrepancy descriptions and statuses.
10. Test fixtures capable of injecting controlled inconsistencies without using production mutation paths.

## 17. Risks and unresolved accounting-policy decisions

The following are explicitly unresolved and must block affected rules until approved:

- Whether a historical account deactivated after posting remains valid for reconciliation.
- Whether duplicate business source references are always an error or can be legitimate for a given future product.
- Whether a customer account may have multiple accounts for the same profile and currency.
- How multi-currency control-account aggregation is presented and whether cross-currency totals may ever be compared.
- Whether non-customer GL reversals must appear in any subsidiary report.
- Whether active reservations with no expiry are permitted indefinitely and what operational aging means.
- What exact database time source governs expiry/cutoff classification.
- Whether audit-event absence is a financial discrepancy, an audit-quality discrepancy, or manual review only.
- Whether a discrepancy report may read detailed customer/account identifiers and under which privacy classifications.
- Whether report summaries/findings are persisted, exported, or both.
- Legal/regulatory/compliance retention duration and deletion/anonymization rules.
- Who may authorize a future financial repair and whether repair requires maker-checker workflow.
- Whether a clean report is allowed when manual-review findings remain.

No rule depending on one of these questions may be implemented as a definitive automatic finding until the decision is recorded and the rule-set version is updated.

## 18. Explicit approval items

### Accounting approval

- Sign conventions for GL and subsidiary balances.
- Severity mapping for each discrepancy code.
- Historical validity of deactivated accounts and corrected mappings.
- Duplicate source/reference policy.
- Treatment of non-customer reversals.
- Treatment of manual-review findings and clean-report eligibility.
- Repair authorization and evidence requirements.

### Operations approval

- Manual versus scheduled cadence.
- Run overlap and retry policy.
- Alert thresholds, escalation paths, and service-level targets.
- Snapshot age and maximum report duration.
- Incomplete-run and interruption handling.
- Operational ownership of finding queues.

### Security approval

- New authorities and separation of duties.
- Dedicated database role and grants.
- Network boundary and secret handling.
- Export controls, encryption, and access logging.
- Repair approval/execution isolation.

### Privacy approval

- Data classification for run summaries, detailed findings, exports, and audit records.
- Minimum identifiers and masking rules.
- Access conditions for customer/account detail.
- Legal-hold interaction.
- Retention and deletion/anonymization behavior.

### Compliance/legal approval

- Retention periods and evidence-preservation rules.
- Regulatory reporting or escalation obligations.
- Whether reconciliation output is a controlled record.
- Cross-border/data-residency constraints, if applicable.

## 19. Staged implementation plan

### Stage 0 — Approval and rule freeze

- Resolve Section 17 policy questions.
- Approve the code catalogue, severity model, and rule-set version 1.
- Approve data classification, retention, permissions, and snapshot model.
- No code or migration changes before sign-off.

### Stage 1 — Read-only query prototype

- Implement a separate read-only service boundary against an isolated database.
- Use a dedicated database role and one repeatable-read snapshot.
- Implement GL and subsidiary-ledger rules first.
- Produce non-persistent summary/detail output with stable evidence keys.
- Add permission and no-DML tests.

### Stage 2 — Reservations and operations

- Add reservation lifecycle/capture rules.
- Add operation state/effect/recovery/reversal rules.
- Add in-flight and manual-review classification.
- Validate against controlled fixtures and existing transaction-engine invariants.

### Stage 3 — Operationalization

- Add approved run metadata, scheduling, audit events, alerting, pagination, exports, and retention controls.
- Add localized messages and Arabic/English parity tests.
- Measure performance and enforce bounded limits.

### Stage 4 — Controlled readiness review

- Run shadow reports in a non-production or approved read-only environment.
- Compare findings with accounting/operations investigations.
- Obtain security, privacy, compliance, and accounting sign-off.
- Production use, if ever approved, remains read-only and does not authorize automatic repair.

### Stage 5 — Separate repair design, if needed

Any repair workflow must be a separate project with separate permissions, approval, maker-checker controls, audit, rollback policy, and accounting authorization. It must not be added to the reconciliation engine implicitly.

## 20. Final status and exactly one next step

**Current specification status:**

- Existing financial posting/linkage controls: VERIFIED for covered paths.
- Independent reconciliation report/service: NOT_IMPLEMENTED.
- Historical divergence scan: NOT_IMPLEMENTED.
- Snapshot/concurrency implementation for the future report: UNVERIFIED until implemented and tested.
- Retention/legal/compliance periods: UNVERIFIED pending approval.
- Repair workflow: NOT_IMPLEMENTED and explicitly out of scope.

**Exactly one recommended next step:** obtain the documented accounting, operations, security, privacy, and compliance approvals for Sections 17–18 and freeze rule-set version 1 before writing any reconciliation-engine code.
