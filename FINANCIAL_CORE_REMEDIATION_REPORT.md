# Financial Core Remediation Report

**Project:** Enterprise Finance Platform
**Task:** Adversarial Financial Core Remediation (Prompt 004)
**Date:** 2026-10-24
**Database:** Isolated PostgreSQL `localhost:5433/platform_test` only
**PostgreSQL version:** 16.15
**Production access:** None
**Domestic transfers/payments:** Not implemented

## 1. Preservation and starting state

The Git state and commit were inspected before any change:

```text
## main...origin/main
 M src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java
?? FINANCIAL_CORE_INTEGRITY_REVIEW.md
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

Starting commit:

```text
755ce3221b252b73dc6f2f06ae03a346bb83d90b
755ce32 2026-10-24T02:22:04+00:00 docs: add project status and roadmap audit
```

The pre-existing modified test, V18 migration, and prior reports were preserved. No commit was amended or rewritten. V1–V18 were not modified, and no migration was created.

## 2. Initial implementation findings

### Task A — Concurrent financial operations

The existing Transaction Engine locks each operation row and the balance service locks the customer-account row while calculating available funds. Reservations also lock the account and are protected by PostgreSQL predicates/triggers. Before this remediation, the repository had a concurrent-operation test for the same operation, but not competing funded operations against one account balance.

**Initial status:** PARTIAL evidence, no confirmed defect.

### Task B — Capture/posting failure boundary

The actual existing order is:

1. Create a reservation.
2. Post the customer-account GL debit.
3. Capture the reservation against the already-posted exact debit.
4. Return the operation result.
5. Commit all local effects in the Transaction Engine transaction.

`captureReservation` rejects a ledger entry unless it is already POSTED, is a customer-account debit for the same account/currency, contains exactly one matching control-account line, and matches the reservation amount. Therefore the current model does not expose a valid “capture before ledger posting” boundary. The meaningful existing injection point is a failure after capture but before the outer transaction commits.

**Initial status:** PARTIAL evidence, no confirmed defect.

### Task C — Recovery/reversal races

The database has a unique partial index on `recovery_of_operation_id`, so one failed operation can have at most one linked recovery. Recovery requires an equivalent FAILED parent. Reversal is only supported for a COMPLETED operation, while recovery is only supported for a FAILED operation. A direct recovery-versus-reversal race on the same parent is therefore not a supported state combination in the current model.

**Initial status:** PARTIAL evidence; the supported concurrent-recovery race was testable, while recovery-versus-reversal is a documented model limitation rather than a reason to invent new behavior.

### Task D — Audit completeness

Normal audit writes use `Propagation.MANDATORY`, so they participate in the surrounding financial transaction. Failure recording uses a separate transaction to retain a sanitized FAILED state and failure audit after local work rolls back. Existing tests covered success and basic failed-work recovery but did not assert the complete event set and absence of a committed completion event for a failure after capture.

**Initial status:** PARTIAL evidence, no confirmed defect.

### Task E — Ledger/subsidiary-ledger consistency

Existing tests covered normal posting, reversal, duplicate requests, concurrent ledger posting, reservation capture, rollback, and recovery in separate scenarios. The missing evidence was a single adversarial operation-level matrix that checks operation state, GL entry, subsidiary movement, reservation, and audit state together after competing operations and after rollback.

**Initial status:** PARTIAL evidence, no confirmed defect.

## 3. Changes made

Only test code and this report were changed by this task:

- `src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java`
- `FINANCIAL_CORE_REMEDIATION_REPORT.md`

No production Java source, database migration, business policy, transfer/payment implementation, or external financial integration was changed.

### New test 1: competing funded operations

`competingFundedOperationsCannotSpendTheSameAvailableBalanceTwice`

Two distinct INITIATED operations each request 15.00 against an account funded with 25.00. The test uses two worker threads, a ready latch, a start latch, and bounded `Future.get` timeouts. It asserts:

- Exactly one operation becomes COMPLETED.
- Exactly one operation becomes FAILED.
- Exactly one posted customer-account GL entry exists for the completed operation.
- Exactly one customer-account subsidiary movement exists for that entry.
- Exactly one matching reservation exists and is CAPTURED.
- The failed operation has no ledger entry, reservation, or subsidiary movement.
- Available balance ends at 10.00.
- The completed operation has exactly the INITIATED, PROCESSING, and COMPLETED audit events.
- The failed operation has exactly the INITIATED, PROCESSING, and FAILED audit events.

### New test 2: failure after capture

`failureAfterCaptureRollsBackOperationLedgerMovementReservationAndCompletionAudit`

The operation work performs the existing reservation → post → capture sequence and then deterministically throws an exception. The test asserts:

- The operation is FAILED with the sanitized failure code.
- No ledger entry or reservation remains linked to the operation.
- No subsidiary-ledger movement remains for the attempted transaction-engine debit.
- No COMPLETED audit event is committed.
- INITIATED, PROCESSING, and FAILED audit events remain as the designed operation/failure record.
- Available balance returns to the original 25.00.

This uses the existing failure behavior and does not add a production-only failure hook.

### New test 3: concurrent recovery attempts

`concurrentRecoveryAttemptsCreateAtMostOneLinkedRecovery`

Two threads submit equivalent recovery commands for the same FAILED parent, with distinct idempotency keys. The test uses latches and bounded timeouts and asserts:

- Exactly one attempt succeeds.
- Exactly one attempt receives `TRANSACTION_OPERATION_IDEMPOTENCY_CONFLICT`.
- Exactly one recovery row links to the failed parent.
- The recovery remains INITIATED until execution.
- The original parent remains FAILED.
- No ledger entry is posted by recovery initiation alone.

The first run of this test failed because the test helper accidentally generated different source/reference/fingerprint values, which Java correctly rejected as non-equivalent. The test data was corrected to reuse all request-equivalence fields from the failed operation while generating only new idempotency keys. The corrected run passed; this was a test defect, not a production defect.

## 4. Validation commands and actual results

### Focused test run — initial attempt

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=FinancialOperationEngineIntegrationTests test
```

Initial result after the first version of the new test:

```text
Tests run: 14
Failures: 1
Errors: 0
Skipped: 0
BUILD FAILURE
```

The failure was caused by invalid test input: both recovery commands differed from the failed parent in source/reference/fingerprint. No production defect was inferred or fixed.

### Focused test run — corrected test

The same command was rerun after correcting the test request fields:

```text
Tests run: 14
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

### Complete suite

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B verify
```

Actual result:

```text
Tests run: 146
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

The suite validated Flyway against the isolated database at schema version 18; no manual migration was executed.

The full suite again emitted the previously documented `127.0.0.1:1 connection refused` scheduler log while the intentional `DevProfileConfigurationTests` probe datasource was active. The URL is defined in `src/test/java/com/example/platform/DevProfileConfigurationTests.java:55-66`; the financial test datasource remains `localhost:5433/platform_test`. This is recorded as test-isolation/operational noise, not a confirmed financial-core defect.

### Diff validation

`git diff --check` completed successfully.

## 5. Confirmed defects and corrections

**Confirmed production defects:** None found in Tasks A–E.

**Confirmed test defect:** The first concurrent-recovery test version constructed non-equivalent recovery requests. It was corrected in test code only by reusing the failed operation’s request-equivalence fields.

**Schema changes required:** None.

**Production corrections required:** None within this task.

## 6. Remaining limitations and unverified scenarios

1. Recovery-versus-reversal on the same parent is not supported by the existing state model because only COMPLETED operations can be reversed and only FAILED operations can be recovered. No new business behavior was invented.
2. The new concurrent debit test uses two competing operations and validates the account-level invariant, but it is not a load or soak test.
3. No process-crash/restart simulation was performed between operation creation, posting, capture, and commit.
4. The audit contract is now asserted for the new success/rollback/concurrent-operation paths, but not exhaustively for every financial module and every possible datastore outage.
5. The scheduler warning from the intentional dev-profile probe remains an environment/test-isolation issue and was not changed because it is outside the financial-core remediation scope.
6. Passing tests do not establish production readiness, regulatory compliance, settlement correctness, external-bank behavior, or domestic-transfer authorization.

## 7. Final decision

The added adversarial evidence closes the specifically identified gaps for:

- Competing funded Transaction Engine operations.
- Atomic rollback after a failure following reservation capture.
- Concurrent recovery initiation.
- Operation/ledger/subsidiary-ledger/reservation/audit assertions for those paths.

The financial core still must not be treated as approved for domestic transfers solely because the suite passes. The unsupported recovery-versus-reversal combination, process-crash behavior, broader outage matrix, and production/non-functional controls remain outside this test-only remediation.

**Decision: remediation tests accepted; domestic-transfer implementation is not authorized by this result.**
