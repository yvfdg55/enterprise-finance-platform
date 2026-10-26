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

The callback service stores verified events in the inbox and deliberately does not itself change financial state. No live provider credentials or provider connection are configured in this repository.

## Generic HTTP ingress (opt-in)

An initial provider-neutral endpoint is available at `POST /api/payments/providers/{PROVIDER_CODE}/callbacks`. It reads the unmodified request body (maximum 64 KiB), extracts `paymentId` from its JSON object, computes SHA-256 over the exact raw bytes, and passes that digest with these headers to the verifier:

```text
X-Payment-Event-Id: <provider event ID>
X-Payment-Signature: <lowercase hexadecimal HMAC-SHA256>
```

The route is absent unless `PAYMENT_CALLBACK_HTTP_ENABLED=true`; it is permitted through authentication/CSRF only at this exact POST path because the HMAC is its authentication. HMAC verification itself remains reject-all unless the matching provider secret is configured. The endpoint only records a verified inbox event and responds `202 Accepted`; it does not mark a payment paid, post a ledger entry, or otherwise mutate financial state.

This generic contract must not be assumed to match an actual payment processor. Before connecting a provider, implement/validate its raw-body rules, timestamp/replay window, signature header, key rotation, content type and event mapping, rate limits, and operational monitoring against the provider's official specification. Do not enable the route on a public deployment until those checks and a provider-specific adapter are approved.

## Verification

`ConfiguredPaymentProviderSignatureVerifierTests` covers valid signatures, tampering, unknown providers, malformed/weak/duplicate secret configuration and the reject-all default. Full application and PostgreSQL integration verification is recorded in `docs/implementation-roadmap.md` after execution.
