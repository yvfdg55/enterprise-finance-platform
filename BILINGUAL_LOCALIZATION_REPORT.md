# Bilingual Localization Foundation Report

**Project:** Enterprise Finance Platform
**Task:** Prompt 005 — Bilingual Foundation: Arabic and English
**Date:** 2026-10-24
**Required locales:** `en`, `ar`
**Test database:** isolated PostgreSQL `localhost:5433/platform_test` only
**Production access:** none
**Financial behavior:** unchanged

## 1. Starting state and preservation

Before changing anything, the repository state and HEAD were inspected:

```text
HEAD: 755ce3221b252b73dc6f2f06ae03a346bb83d90b
755ce32 2026-10-24T02:22:04+00:00 docs: add project status and roadmap audit
```

The branch was `main`, aligned with `origin/main`. Existing work was already present and was preserved without staging, committing, amending, rewriting, or deleting:

```text
 M src/test/java/com/example/platform/FinancialOperationEngineIntegrationTests.java
?? FINANCIAL_CORE_INTEGRITY_REVIEW.md
?? FINANCIAL_CORE_REMEDIATION_REPORT.md
?? TRANSACTION_RECOVERY_FIX_REPORT.md
?? src/main/resources/db/migration/V18__guard_transaction_recovery_request_equivalence.sql
```

No Flyway migration was changed or created. No production database or external financial service was accessed.

## 2. Existing localization support discovered

The project already had a localization foundation rather than starting from zero:

- `LocaleConfiguration` defined a Spring `MessageSource` and an `AcceptHeaderLocaleResolver`.
- Supported locales were already `Locale.ENGLISH` and Arabic `ar`.
- English was already the default locale.
- `messages_en.properties` and `messages_ar.properties` existed and were UTF-8 resources.
- `ApiExceptionHandler` resolved application errors through `LocaleContextHolder` and returned a structured `ApiErrorResponse` containing timestamp, HTTP status, stable `code`, localized `message`, and trace ID.
- `IdentitySecurityErrorHandler` already localized unauthenticated and forbidden responses before controller handling.
- Domain/application exceptions already separated stable machine-readable error codes from message keys.
- Existing integration tests covered English and Arabic API messages for validation, not-found, authentication, authorization, identity lifecycle, MFA, KYC, customer, and other domain errors.
- Existing localization tests covered direct bundle lookup, Arabic request handling, English request handling, and default English behavior.

The two production bundles were compared as UTF-8 property files:

```text
English keys: 132
Arabic keys:  132
Only in English: none
Only in Arabic:  none
```

The existing project therefore had broad translation coverage for all currently defined message keys. No new user-facing business messages were invented.

## 3. Localization contract established

### Locale resolution

For normal MVC requests, `AcceptHeaderLocaleResolver` is the single Spring locale resolver:

- `en` resolves to English.
- `ar` resolves to Arabic.
- Regional Arabic values such as `ar-EG` resolve through the supported Arabic language bundle.
- Missing `Accept-Language` resolves to English.
- An unsupported locale such as `fr-FR` resolves to the English default.
- Machine-readable error codes are never translated or changed by locale.

Security errors occur before normal MVC controller handling, so `IdentitySecurityErrorHandler` retains its dedicated request-header resolution for the same two supported locales, with English as the safe default for missing, unsupported, or malformed headers. This preserves localized 401/403 responses without introducing a second message framework.

### Message lookup and fallback

`LocaleConfiguration` now configures the existing Spring `ResourceBundleMessageSource` with:

```text
messages, messages_en
```

The first basename supplies the requested locale (`messages_ar` or `messages_en`); the explicit English basename is the deterministic fallback for a future partial Arabic bundle. System-locale fallback remains disabled and message encoding remains UTF-8.

If a message key is absent from both bundles, `setUseCodeAsDefaultMessage(true)` returns the stable message code instead of throwing `NoSuchMessageException`. This prevents a missing translation from converting an otherwise safe API error into an unrelated 500 response. The fallback code is an operational safety fallback, not a claim that the user-facing translation is complete.

### Validation and business errors

- Bean Validation errors use stable codes such as `VALIDATION_ERROR` and localized message keys.
- Application/domain exceptions carry stable codes and message keys separately.
- API error serialization keeps the code identical across `en` and `ar`; only the human-readable message changes.
- Database identifiers, enum values, authorization keys, ledger identifiers, transaction identifiers, and audit event codes remain untranslated.
- No translated text was placed in financial calculation, posting, reservation, or transaction-state logic.

## 4. Files changed for this task

### Production configuration

- `src/main/java/com/example/platform/config/LocaleConfiguration.java`
  - Added explicit English bundle fallback.
  - Disabled missing-key exceptions by returning the message code as the final safe fallback.
  - Preserved UTF-8 and disabled system-locale fallback.
  - No financial behavior changed.

### Tests

- `src/test/java/com/example/platform/LocalizationIntegrationTests.java`
  - Added unsupported-locale fallback coverage.
  - Added regional Arabic (`ar-EG`) resolution coverage.
  - Added missing-translation safe fallback coverage.

- `src/test/java/com/example/platform/ApiErrorHandlingIntegrationTests.java`
  - Added a test proving `VALIDATION_ERROR` remains identical for English and Arabic while response messages differ.

All existing tests and prior modifications were preserved.

### Documentation

- `BILINGUAL_LOCALIZATION_REPORT.md` — this report.

No migration, financial source, API error-code contract, or database schema was changed.

## 5. Test coverage and actual results

### Focused localization run

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B -Dtest=LocalizationIntegrationTests,ApiErrorHandlingIntegrationTests test
```

Final focused result after the stable-code test was added:

```text
Tests run: 19
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

Breakdown:

- `ApiErrorHandlingIntegrationTests`: 11 passed.
- `LocalizationIntegrationTests`: 8 passed.

The tests assert actual response bodies and content, not only application startup.

### Complete suite

Command:

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
export TEST_DATABASE_PASSWORD="<temporary-test-password>"
export SPRING_PROFILES_ACTIVE=test
./mvnw -B verify
```

Final result on the final source state:

```text
Tests run: 150
Failures: 0
Errors: 0
Skipped: 0
BUILD SUCCESS
```

Flyway validated all 18 migrations against the isolated PostgreSQL 16.15 database and reported the schema current; no migration was executed by this task.

The full suite still emits the previously known scheduler probe message showing a refused connection to `127.0.0.1:1` from the intentional `DevProfileConfigurationTests` test configuration. The suite completed successfully, and the financial/test datasource remained `localhost:5433/platform_test`. This was not changed because it is outside localization scope.

### Diff validation

`git diff --check` completed successfully.

## 6. Translation coverage and gaps

### Covered

- English and Arabic message bundles are present and currently have identical key sets: 132 each.
- Direct message lookup is tested for both languages.
- Request-level locale selection is tested.
- Default locale behavior is tested.
- Unsupported locale behavior is tested.
- Regional Arabic behavior is tested.
- Missing-key safety fallback is tested.
- Validation message localization is tested.
- Business error localization is covered by existing domain integration tests.
- Stable error codes across supported locales are explicitly tested.
- Existing authorization and financial tests continue to pass under the same behavior.

### Remaining gaps

- No frontend or mobile localization was implemented.
- No Arabic RTL or English LTR layout metadata/UI behavior exists in this backend-only task.
- There is no localized API documentation or client SDK contract yet.
- Security error locale resolution duplicates a small amount of locale-selection logic rather than sharing a single injectable resolver; it currently follows the same supported-locale/default rules and did not require unrelated refactoring.
- The final message-code fallback is deliberately safe but is not a substitute for a translation. Translation parity should remain a build/review invariant as new message keys are added.
- No locale-sensitive monetary parsing or formatting was introduced; financial amounts, currencies, identifiers, authorization outcomes, ledger entries, idempotency keys, audit identifiers, and transaction state transitions remain language-independent.

## 7. Backward-compatibility and risk assessment

The changes are backward-compatible for existing clients:

- Existing error codes are unchanged.
- Existing English and Arabic messages remain unchanged.
- Existing default behavior remains English.
- Existing API response structure remains unchanged.
- Missing-key behavior becomes safer and deterministic instead of throwing a message-resolution exception.
- No persisted data, schema, financial calculation, authorization rule, or transaction behavior changed.

The principal remaining risk is operational translation drift when future keys are added to only one bundle. The explicit English fallback prevents an API failure but does not prove that the Arabic translation is complete; parity checks should remain part of future localization changes.

## 8. Final decision

The backend bilingual foundation meets the acceptance criteria for this task: tested Arabic and English resolution, deterministic default and unsupported-locale behavior, safe missing-key fallback, stable API error codes, and no change to financial semantics.

This does **not** mean the complete application is bilingual. Web RTL/LTR presentation, mobile localization, localized documentation, and broader client-facing language policies remain future work. Domestic transfers, payments, and new financial products were not started.
