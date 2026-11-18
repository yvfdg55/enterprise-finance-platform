# EnterpriseMind AI — Implementation Roadmap

**Planning basis:** one cross-functional squad of 6–8 people, managed cloud, English-first MVP, no ERP write-back. Estimates are directional and should be re-planned after architecture review.

## Phase 0 — Discovery and architecture (current)

**Outcome:** Approved product boundaries, threat model, data model, API contract draft, cost assumptions, ADRs, and pilot success criteria.

Exit criteria: stakeholder review completed; unresolved decisions assigned owners and dates; no application code required.

## Phase 1 — Platform foundation (Weeks 1–4)

- Repository, CI/CD, IaC, environments, secrets, observability baseline.
- OIDC integration, tenant/workspace/membership model, RBAC skeleton.
- PostgreSQL migrations, object storage, audit event contract.
- API conventions, request IDs, idempotency, rate limits.

Exit criteria: authenticated tenant admin can create workspace and pass isolation tests.

## Phase 2 — Document ingestion and retrieval (Weeks 5–9)

- Upload sessions, malware scan, object versioning, ingestion state machine.
- PDF/DOCX/XLSX/TXT parsers, OCR adapter, normalization, chunk provenance.
- Embeddings, lexical/vector indexing, ACL filtering, search UI/API.
- Ingestion benchmarks and poison-file handling.

Exit criteria: representative corpus is searchable with page/sheet citations and tested deletion.

## Phase 3 — Governed RAG and evaluation (Weeks 10–13)

- Conversation API, retrieval pipeline, reranking, model gateway, citation rendering.
- Prompt-injection defenses, evidence-gap behavior, token/cost controls.
- Golden-set evaluation for recall, citation correctness, hallucination, and latency.

Exit criteria: quality and safety thresholds met on pilot corpus; provider terms approved.

## Phase 4 — Financial analytics (Weeks 14–18)

- Source import batch contract, canonical dimensions, financial facts.
- Versioned metric definitions, deterministic variance calculation, freshness/lineage.
- Read-only dashboards and evidence export.

Exit criteria: finance owners approve metric definitions and reconcile sample outputs to source data.

## Phase 5 — Specialized agents and pilot hardening (Weeks 19–24)

- Agent state machine, typed tools, approvals, Document Analyst and Variance Analyst.
- Close checklist assistance, usage metering, support diagnostics, admin controls.
- Disaster recovery drill, penetration test, incident runbook, accessibility review.

Exit criteria: pilot readiness review, signed risk acceptances, support and rollback plan.

## Phase 6 — Pilot and scale (Weeks 25–32)

- 2–5 design partners, weekly quality review, telemetry-driven tuning.
- Connector prioritization, tenant isolation tiering, cost optimization.
- Decide whether to add warehouse, dedicated tenants, Arabic localization, or enterprise SSO expansion.

## Workstream ownership

- Product/finance: metric definitions, pilot workflows, acceptance tests.
- Platform: tenancy, infrastructure, reliability, CI/CD.
- Data/AI: ingestion, retrieval, evaluation, model gateway.
- Security: threat model, controls, reviews, incident readiness.
- Design/frontend: workspace, search, chat, analytics, accessibility.

## Critical dependencies

Cloud/provider selection, identity provider, model-provider terms, parser/OCR quality, source-system access, customer data samples, and compliance requirements.

## Go/no-go gates

- Gate A: tenant isolation and authentication.
- Gate B: ingestion quality and deletion.
- Gate C: citation quality and prompt-injection resistance.
- Gate D: analytics reconciliation and metric governance.
- Gate E: security, backup restore, DR, support, and pilot readiness.

## Assumptions and unresolved decisions

Timeline assumes no bespoke ERP connector before pilot, a stable design-partner corpus, and timely security/legal review. Unresolved: staffing, cloud/provider procurement, compliance scope, and whether pilot requires SSO/SAML on day one.
