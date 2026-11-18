# EnterpriseMind AI — Architecture Decision Records

> This file is included as a Phase 0 companion to the requested deliverables. Decisions marked **Proposed** require review before implementation.

## ADR-001 — Separate control plane and asynchronous data plane

**Status:** Proposed  
**Decision:** Keep synchronous tenant/API operations separate from queue-driven ingestion, embeddings, and heavy analytics workers.  
**Rationale:** Protect API latency, enable retries/backpressure, and isolate untrusted parsers.  
**Consequences:** Requires durable queue, job state, idempotency, and operational tooling.  
**Alternatives rejected:** Synchronous upload-and-index flow due to timeout and reliability risk.

## ADR-002 — PostgreSQL as transactional system of record

**Status:** Proposed  
**Decision:** Use PostgreSQL for tenant metadata, memberships, ACLs, job state, metric definitions, and canonical financial metadata.  
**Rationale:** Strong transactions, constraints, RLS, mature backups, and broad operational support.  
**Consequences:** Search/vector indexes remain derived and rebuildable; analytics may later move to a warehouse.  
**Open question:** Cloud-managed PostgreSQL vendor and HA tier.

## ADR-003 — Pooled logical tenancy for standard tier

**Status:** Proposed  
**Decision:** Start with pooled services plus mandatory tenant IDs, RLS, index filters, object prefixes, and automated isolation tests; support dedicated tiers later.  
**Rationale:** Lower MVP cost and faster operations while preserving a path to regulated isolation.  
**Consequences:** Isolation controls become critical-path engineering and must be defense in depth.  
**Open question:** Which customers require dedicated databases or keys from day one?

## ADR-004 — Hybrid retrieval with evidence-first RAG

**Status:** Proposed  
**Decision:** Combine lexical and vector retrieval, ACL-filter before reranking/prompting, and return citations/evidence gaps.  
**Rationale:** Financial work needs exact identifiers as well as semantic recall.  
**Consequences:** More infrastructure and evaluation work than vector-only search.  
**Alternatives rejected:** Vector-only retrieval because exact account names, codes, and figures are common.

## ADR-005 — Deterministic financial calculations separate from LLM generation

**Status:** Proposed  
**Decision:** Compute amounts, variances, and ratios in typed services; use the LLM to explain results with citations.  
**Rationale:** Reduces arithmetic errors and makes results reproducible/auditable.  
**Consequences:** Requires governed metric definitions and canonical dimensions.  
**Alternatives rejected:** Asking the LLM to calculate directly.

## ADR-006 — Bounded agents with explicit approvals

**Status:** Proposed  
**Decision:** Implement specialized state-machine agents with typed allow-listed tools; no payment/journal side effects in MVP.  
**Rationale:** Limits blast radius and makes runs inspectable.  
**Consequences:** Lower apparent autonomy but materially better safety and compliance posture.  
**Open question:** Approval UX and customer policy granularity.

## ADR-007 — Managed cloud primitives for MVP

**Status:** Proposed  
**Decision:** Prefer managed database, object storage, queue, search/vector, secrets, and observability services.  
**Rationale:** Small team, faster delivery, less undifferentiated operations.  
**Consequences:** Vendor dependence and potentially higher unit costs at scale.  
**Open question:** Primary cloud, region, and portability requirements.

## ADR-008 — Version all material AI and finance behavior

**Status:** Proposed  
**Decision:** Version prompts, models, parsers, chunking, metric formulas, policies, and retrieval configuration; store IDs with outputs.  
**Rationale:** Reproducibility, auditability, rollback, and safe evaluation.  
**Consequences:** More metadata and migration discipline.  
**Alternatives rejected:** Mutable global prompts/formulas.

## ADR-009 — Treat uploaded content as untrusted data

**Status:** Proposed  
**Decision:** Uploaded documents cannot override system/developer policy or authorize tools; prompt-injection defenses and red-team tests are mandatory.  
**Rationale:** Documents may contain malicious instructions or poisoned content.  
**Consequences:** Some legitimate instruction-like content may be summarized rather than executed.

## ADR-010 — Read-only financial integration for MVP

**Status:** Proposed  
**Decision:** Import and analyze data; do not post journals, alter ERP records, or initiate payments.  
**Rationale:** Keeps the first release within a defensible risk boundary.  
**Consequences:** Users must complete operational actions in systems of record.  
**Exit condition:** Separate architecture, threat, compliance, and customer-approval review.

## Decision review checklist

- [ ] CTO approval of architecture boundaries.
- [ ] Finance-owner approval of metric and data semantics.
- [ ] Security approval of tenancy, model egress, and agent controls.
- [ ] Legal/compliance review of residency and provider terms.
- [ ] SRE approval of SLO, RPO/RTO, and restore plan.
- [ ] Product approval of MVP/non-MVP boundary.
