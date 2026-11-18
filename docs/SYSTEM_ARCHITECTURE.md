# EnterpriseMind AI — System Architecture

**Status:** Proposed; architecture review required before implementation.

## 1. Architectural principles

1. Tenant context is mandatory at every request, job, query, and audit event.
2. External financial systems remain authoritative for transactions; EnterpriseMind is an intelligence and workflow layer.
3. Evidence before generation: RAG answers and agent outputs must carry source lineage or explicitly state uncertainty.
4. Asynchronous boundaries isolate ingestion and model latency from the synchronous API.
5. Side effects are deny-by-default and require explicit policy, authorization, and human approval.
6. Every material decision is versioned: metric definition, prompt, model, parser, and policy.

## 2. Complete logical architecture

```mermaid
flowchart TB
  subgraph Users[Users and operators]
    U1[Executive]
    U2[Finance analyst]
    U3[Accountant / auditor]
    U4[Tenant administrator]
    O1[Platform operator]
  end

  subgraph Edge[Edge and identity]
    WAF[WAF / DDoS protection]
    GW[API gateway]
    IDP[OIDC / SAML identity provider]
    AUTH[AuthN/AuthZ and tenant context]
  end

  subgraph App[Application control plane]
    API[Versioned REST API]
    CHAT[Streaming chat API]
    TEN[Tenancy and membership service]
    DOC[Document service]
    SEARCH[Search service]
    METRIC[Metric and analytics service]
    AGENT[Agent orchestrator]
    AUDIT[Audit and usage service]
    POLICY[Policy / approval service]
  end

  subgraph Async[Async data plane]
    BUS[Durable queue / event bus]
    ING[Ingestion workers]
    OCR[OCR and parser adapters]
    CHUNK[Normalizer and chunker]
    EMB[Embedding worker]
    INDEX[Index writer]
    ETL[Financial ETL workers]
  end

  subgraph AI[AI runtime]
    RETR[Retriever: hybrid + ACL filters]
    RERANK[Cross-encoder / reranker]
    LLM[LLM gateway]
    TOOLS[Allow-listed agent tools]
    EVAL[Quality and safety evaluator]
  end

  subgraph Data[Data stores]
    SQL[(PostgreSQL: tenant metadata, metrics, ACLs)]
    OBJ[(Object storage: originals, versions, exports)]
    VEC[(Vector index)]
    FTS[(Keyword / hybrid search index)]
    CACHE[(Redis cache and rate limits)]
    LEDGER[(Append-only audit store)]
    WH[(Analytics warehouse / materialized facts)]
  end

  subgraph External[External systems]
    ERP[ERP / accounting systems]
    MAIL[Email / notification provider]
    OBS[Logs, metrics, traces, SIEM]
    KMS[KMS / secrets manager]
  end

  U1 & U2 & U3 & U4 --> WAF --> GW
  O1 --> GW
  GW --> IDP
  GW --> AUTH
  AUTH --> API & CHAT
  API --> TEN & DOC & SEARCH & METRIC & AGENT & AUDIT & POLICY
  CHAT --> SEARCH --> RETR --> RERANK --> LLM
  CHAT --> AGENT
  AGENT --> POLICY
  AGENT --> TOOLS
  TOOLS --> ERP
  DOC --> OBJ
  DOC --> BUS
  BUS --> ING
  ING --> OCR --> CHUNK --> EMB --> INDEX
  INDEX --> VEC & FTS
  ERP --> ETL --> WH
  METRIC --> SQL & WH
  SEARCH --> SQL
  TEN --> SQL
  POLICY --> SQL
  AUDIT --> LEDGER
  API & CHAT & BUS --> CACHE
  API & CHAT & ING & AGENT --> OBS
  API & ING & LLM --> KMS
  LLM --> EVAL
  AUDIT --> OBJ
  API --> MAIL
```

## 3. Major components

- **Edge:** Terminates TLS, applies WAF rules, request IDs, body limits, and coarse rate limits.
- **Auth and tenant context:** Validates identity tokens, resolves tenant/workspace membership, and issues an immutable request context used by every downstream call.
- **Control plane services:** Manage metadata and policies; they do not store raw source files in PostgreSQL.
- **Ingestion data plane:** Converts untrusted files to normalized representations through isolated workers and durable checkpoints.
- **AI runtime:** Centralizes model calls, prompt templates, redaction, token budgets, provider routing, citations, and safety evaluations.
- **Data stores:** Use PostgreSQL for transactional metadata and ACLs; object storage for binary artifacts; hybrid indexes for retrieval; warehouse/materialized facts for analytics.

## 4. Multi-tenant architecture

The MVP uses pooled application services with strict logical tenant isolation. Every tenant-owned table includes `tenant_id`, database access is protected by PostgreSQL row-level security where feasible, and service queries require a server-derived tenant context rather than a client-supplied filter alone.

Recommended isolation tiers:

- **Standard:** Pooled PostgreSQL schema/database and pooled indexes with mandatory tenant filters.
- **Regulated:** Dedicated database and index namespace; same control plane, stronger network and key separation.
- **Dedicated:** Separate account/project and customer-managed key option, subject to commercial feasibility.

Object keys follow `tenant/{tenant_id}/workspace/{workspace_id}/document/{document_id}/version/{version_id}`. Index documents carry tenant and authorization attributes. Cross-tenant queries are prohibited in product paths; support diagnostics require break-glass approval and are logged.

## 5. Document ingestion architecture

1. Upload API validates file type, size, checksum, tenant quota, and malware scan request.
2. Original is encrypted and stored immutably; metadata and a processing job are committed transactionally.
3. Queue workers perform virus scanning, file-type detection, OCR/parser extraction, normalization, table extraction, language detection, and PII classification.
4. Normalized content is chunked with page/sheet/row provenance. Each chunk receives a content hash and parser version.
5. Embeddings and lexical terms are generated asynchronously and written with tenant/ACL metadata.
6. A consistency check marks the document searchable only when all required index writes succeed.
7. Failures are retryable with bounded backoff; poison files enter a quarantine/dead-letter queue and remain visible to administrators.

## 6. RAG architecture

The retrieval pipeline is hybrid: lexical search for exact financial terms and identifiers plus vector search for semantic recall. Candidate results are filtered by tenant, workspace, document status, retention state, and user authorization before reranking. The prompt includes source snippets, document identifiers, page/sheet locations, timestamps, metric definitions, and explicit instructions not to invent figures.

Answers should return: response text, citations, retrieved evidence IDs, coverage/confidence signals, model ID, prompt version, retrieval parameters, and an evidence-gap message when citations are insufficient. Prompt-injection content from documents is treated as untrusted data, never as system instructions.

## 7. Financial analytics architecture

The financial layer separates raw facts from governed metrics:

- Raw imported records are immutable and source-tagged.
- Canonical dimensions include tenant, legal entity, account, cost center, currency, period, scenario, and source system.
- Metric definitions are versioned formulas with scope, unit, aggregation, time semantics, and approval status.
- Materialized facts support common dashboards; ad hoc calculations run through a constrained query service.
- Every displayed number exposes data freshness, source system, transformation version, and metric definition ID.

No MVP component posts accounting entries. Variance explanations combine deterministic calculations with cited contextual documents.

## 8. Multi-agent architecture

Agents are specialized, bounded workflows rather than unrestricted autonomous personas:

- **Document Analyst:** retrieves and summarizes source evidence.
- **Variance Analyst:** computes deterministic variance and drafts an explanation.
- **Close Coordinator:** tracks approved checklist tasks and identifies blockers.
- **Policy Assistant:** answers policy questions with citations.

The orchestrator uses a state machine: intake → plan → retrieve/compute → validate → draft → approval (if required) → complete. Tools are allow-listed, typed, tenant-aware, time-limited, and idempotent. No agent may call arbitrary URLs, execute arbitrary code, alter permissions, post journal entries, or initiate payments in MVP.

## 9. Security architecture

Security controls are detailed in `docs/SECURITY_THREAT_MODEL.md`. Core controls include OIDC/SAML-ready identity, MFA through the IdP, short-lived tokens, least privilege RBAC/ABAC, KMS-backed encryption, network segmentation, secret rotation, supply-chain scanning, content sanitization, model gateway policy enforcement, audit logging, backup testing, and incident response.

## 10. Infrastructure baseline

Managed cloud primitives are preferred for MVP: WAF/API gateway, container runtime, managed PostgreSQL, encrypted object storage, managed queue, Redis, vector/search service, secrets/KMS, centralized logs/traces/metrics, and CI/CD with infrastructure as code. The system must support a later dedicated-tenant deployment without changing domain APIs.

## 11. Reliability and operations

Use idempotency keys for uploads and external imports; transactional outbox for events; dead-letter queues; health/readiness checks; circuit breakers for model and ERP providers; backpressure on ingestion; and graceful degradation from semantic retrieval to lexical search. Define SLOs and alerts before pilot.

## 12. Assumptions and unresolved decisions

Assumptions: managed cloud is acceptable, PostgreSQL is the transactional source, queue-driven workers are available, and external model calls can be region-controlled. Unresolved: primary cloud, exact search engine, warehouse choice, model providers, connector protocols, regulated isolation tier, and whether tenant-specific encryption keys are mandatory.

## 13. Architecture review checklist

- [ ] Tenant context is created once and cannot be overridden by client input.
- [ ] RLS/index/object-store isolation tests cover positive and negative cases.
- [ ] Every ingestion stage is retryable, observable, and idempotent.
- [ ] Search results are ACL-filtered before prompt construction.
- [ ] Answers expose citations and evidence gaps.
- [ ] Metric definitions and transformations are versioned and approved.
- [ ] Agent tools are allow-listed, typed, scoped, and approval-aware.
- [ ] No MVP workflow can post entries or move money.
- [ ] Backups, restores, RPO/RTO, and deletion workflows are tested.
- [ ] Threat model, penetration test plan, and incident runbooks are approved.
