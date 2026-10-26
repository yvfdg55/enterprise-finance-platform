# Payment provider callback signing

## Current behavior

Payment callback verification remains reject-all unless `PAYMENT_CALLBACK_HMAC_SECRETS` is explicitly supplied. The setting is a semicolon-separated list of `PROVIDER_CODE=BASE64_SECRET` entries, for example:

```text
PAYMENT_CALLBACK_HMAC_SECRETS=TEST_GATEWAY=<base64-encoded-random-secret-of-at-least-32-bytes>
```

Use a distinct, randomly generated secret for each provider and deliver it through the deployment secret manager. Do not put real credentials in source control, application YAML, logs, or command-line arguments. A non-empty malformed value or a decoded secret shorter than 32 bytes fails application startup rather than silently enabling weak verification.

## Signature construction

The callback service accepts a lowercase 64-character hexadecimal HMAC-SHA256 signature over this UTF-8 canonical string:

```text
PROVIDER_CODE\nPROVIDER_EVENT_ID\nPAYLOAD_SHA256_HEX
```

`PAYLOAD_SHA256_HEX` is the lowercase SHA-256 digest of the exact provider payload bytes. The event ID and digest are therefore both authenticated; provider lookup selects the independent secret. Comparison uses constant-time `MessageDigest.isEqual`. The verifier rejects unknown providers, malformed signatures and altered signed fields. Inbox uniqueness and digest comparison enforce idempotent receipt and reject reuse of an event ID with a different payload digest.

The existing callback service stores verified events in the inbox and deliberately does not itself change financial state. This verifier is not a substitute for a provider-specific HTTP adapter: a production adapter must preserve the exact raw request bytes, compute the digest before parsing, enforce transport limits and provider-specific authentication/header rules, and only then call the inbox service. No live provider credentials or provider connection are configured in this repository.

## Verification

`ConfiguredPaymentProviderSignatureVerifierTests` covers valid signatures, tampering, unknown providers, malformed/weak/duplicate secret configuration and the reject-all default. Full application and PostgreSQL integration verification is recorded in `docs/implementation-roadmap.md` after execution.
