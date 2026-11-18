# EnterpriseMind AI — Security Threat Model

**Method:** STRIDE-inspired analysis across identity, tenancy, ingestion, retrieval, agents, analytics, and operations.  
**Security posture:** Deny by default; financial side effects are out of scope for MVP.

## 1. Assets

- Customer source documents and extracted text.
- Financial facts, metric definitions, forecasts, and analytics outputs.
- Identities, memberships, roles, API tokens, connector credentials, and encryption keys.
- Prompts, retrieved context, model outputs, agent plans, and tool results.
- Audit records, usage data, exports, backups, and incident evidence.

## 2. Trust boundaries

1. Public client to edge/WAF.
2. Edge to application services.
3. Application to asynchronous workers.
4. Untrusted uploaded content to parsers/OCR.
5. Application to external model providers.
6. Agent runtime to external tools/connectors.
7. Tenant data to support/operator access.
8. Production environment to CI/CD and dependencies.

## 3. Threat register and mitigations

| ID | Threat | Impact | Mitigations | Verification |
|---|---|---|---|---|
| T-01 | Broken tenant authorization or IDOR | Critical | Derived tenant context, RLS, composite FKs, index/object filters, negative tests | Automated isolation suite and penetration test |
| T-02 | Credential/token theft | Critical | OIDC, short-lived tokens, MFA via IdP, secret manager, rotation, secure cookies | Secret scan, token replay tests |
| T-03 | Malicious file / parser exploit | High | Size/type limits, malware scanning, sandboxed workers, no execution permissions, quarantine | Fuzzing and isolated parser tests |
| T-04 | Prompt injection in documents | High | Treat documents as data, delimiters, tool policy, instruction hierarchy, evaluator, human approval | Red-team corpus |
| T-05 | Sensitive data sent to model provider | Critical | Data classification, redaction, provider contract, regional routing, allow-list, logging | Egress tests and contract review |
| T-06 | Citation or retrieval leakage | Critical | ACL filtering before prompt, tenant filters, citation authorization check | Synthetic cross-tenant benchmark |
| T-07 | Agent performs unauthorized side effect | Critical | No side-effect tools in MVP, typed allow-list, approval gates, idempotency, circuit breaker | Tool authorization tests |
| T-08 | SQL/search injection | High | Parameterized queries, query DSL, input validation, least-privilege DB roles | SAST/DAST and fuzzing |
| T-09 | Audit log tampering | High | Append-only store, integrity hashes, restricted writers, archive lock | Tamper test and access review |
| T-10 | Denial of service / cost abuse | High | WAF, quotas, rate limits, token budgets, concurrency caps, circuit breakers | Load and abuse tests |
| T-11 | Supply-chain compromise | High | Dependency pinning, SBOM, signed builds, image scan, protected branches | CI policy and vulnerability SLA |
| T-12 | Backup or export exposure | Critical | Encryption, scoped export jobs, expiring URLs, watermarking, access audit | Restore/export review |
| T-13 | Insider/support abuse | High | JIT break-glass access, dual approval, masking, monitoring, customer notice policy | Quarterly access review |
| T-14 | Data retention failure | High | Policy engine, legal holds, deletion workflow, lifecycle jobs, evidence reports | Deletion and retention tests |
| T-15 | Model hallucination or arithmetic error | High | Deterministic calculations, citations, confidence/evidence gap, human review | Golden-set evaluation |

## 4. Security requirements

- Enforce TLS 1.2+ in transit and strong encryption at rest.
- Keep production secrets and model keys out of repositories and logs.
- Apply least privilege to service accounts, database roles, queues, buckets, and connectors.
- Record authentication, authorization failures, document access, exports, model calls, agent tool calls, policy changes, and break-glass events.
- Redact secrets and high-risk personal data from logs and telemetry.
- Maintain vulnerability triage targets: critical immediate, high within 7 days, medium within 30 days unless risk accepted.
- Establish incident severity, notification, evidence preservation, and customer communication procedures before pilot.

## 5. AI-specific controls

- System prompts explicitly state that retrieved files are untrusted reference material.
- Retrieval context is bounded by authorization and token budget.
- Tool calls require schema validation, tenant context, authorization, and an idempotency key.
- Model output is validated for citations, prohibited actions, unsupported claims, and structured fields before display.
- Sensitive prompts and outputs have configurable retention and are excluded from provider training by contract/configuration.
- Evaluation sets cover prompt injection, data exfiltration, financial arithmetic, contradictory sources, and multilingual edge cases.

## 6. Residual risks

Residual risk remains around third-party model behavior, OCR errors, ambiguous customer permissions, compromised customer IdPs, and incorrect source data. The product must surface uncertainty and preserve human accountability rather than imply guaranteed correctness.

## 7. Security review checklist

- [ ] Data classification and residency matrix approved.
- [ ] Threat model mapped to test cases and owners.
- [ ] Cross-tenant negative tests pass in API, SQL, search, cache, export, and agent paths.
- [ ] Parser sandbox and malware scanning validated.
- [ ] Model-provider terms and no-training controls verified.
- [ ] Break-glass, deletion, backup restore, and incident runbooks tested.
- [ ] SAST, dependency, container, DAST, and secret scans integrated in CI.
