# EnterpriseMind AI — Risk Register

**Scoring:** Probability (P) and Impact (I) are 1–5; score = P × I. High ≥15, Medium 8–14, Low ≤7. Owners are role placeholders until named.

| ID | Risk | P | I | Score | Mitigation / response | Owner | Trigger |
|---|---|---:|---:|---:|---|---|---|
| R-01 | Cross-tenant data exposure | 2 | 5 | 10 | RLS, defense-in-depth filters, negative tests, penetration testing, break-glass controls | Security lead | Any isolation test failure |
| R-02 | Hallucinated or unsupported financial answer | 4 | 5 | 20 | Deterministic metrics, citations, evidence-gap refusal, golden-set evaluation, human review | AI lead | Unsupported claim rate above threshold |
| R-03 | Prompt injection exfiltrates data or triggers tools | 3 | 5 | 15 | Untrusted-context policy, tool allow-list, output validation, red-team corpus | AI/security | Successful injection in evaluation |
| R-04 | Parser/OCR errors corrupt evidence | 4 | 4 | 16 | Preserve originals, page/sheet provenance, confidence flags, manual retry/quarantine | Data lead | Extraction benchmark regression |
| R-05 | Model provider outage or policy change | 3 | 4 | 12 | Gateway abstraction, fallback model, circuit breaker, provider contract review | Platform lead | Error/latency SLO breach |
| R-06 | Cloud cost exceeds unit economics | 4 | 4 | 16 | Token/storage quotas, caching, batch embeddings, usage alerts, budget caps | Finance/platform | Monthly unit cost above target |
| R-07 | Customer source data is incomplete or contradictory | 4 | 4 | 16 | Freshness/lineage, conflict surfacing, import validation, human reconciliation | Product/finance | Reconciliation failure |
| R-08 | Compliance/data-residency requirements discovered late | 3 | 5 | 15 | Discovery questionnaire, region matrix, legal review, isolation tiers | CTO/legal | Enterprise deal blocker |
| R-09 | ERP connector scope delays MVP | 3 | 3 | 9 | Start with batch CSV/API contract; prioritize one connector after pilot | Product | Connector not available by Phase 4 |
| R-10 | Weak auditability prevents regulated adoption | 2 | 5 | 10 | Immutable events, evidence exports, access reviews, retention controls | Security/product | Audit review gap |
| R-11 | Ingestion queue backlog affects freshness | 3 | 3 | 9 | Autoscaling, backpressure, queue SLOs, priority lanes, DLQ | Platform | Age of oldest job above SLO |
| R-12 | Privileged insider or support misuse | 2 | 5 | 10 | JIT access, dual approval, masking, monitoring, customer notification policy | Security | Unusual support access |
| R-13 | Backup restore fails when needed | 2 | 5 | 10 | PITR, immutable object versions, quarterly restore drills, RTO tracking | SRE | Restore drill failure |
| R-14 | Metric definitions lack finance-owner approval | 3 | 4 | 12 | Versioned registry, approval workflow, visible definition IDs | Finance lead | Unapproved metric used in report |
| R-15 | Scope expands into autonomous finance operations | 4 | 4 | 16 | Explicit non-MVP boundary, ADR approval, side-effect deny-by-default | Product/CTO | Request for posting/payment tool |

## Top risks requiring pre-pilot action

R-02, R-03, R-04, R-06, R-08, and R-15 require named owners, measurable thresholds, and test evidence before a customer pilot. Residual risks should be accepted by the appropriate executive, not implicitly by engineering.

## Risk review cadence

Review weekly during implementation and at every roadmap gate. Closed risks retain their evidence. Any change to tenant isolation, model provider, financial write-back, or data residency triggers an architecture and threat-model review.
