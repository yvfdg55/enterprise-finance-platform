# EnterpriseMind AI — Database Design

**Status:** Logical design; physical schema and migrations are implementation-phase work.

## 1. Storage strategy

| Concern | Recommended store | Rationale |
|---|---|---|
| Tenant, identity mappings, ACLs, jobs, metric definitions | PostgreSQL | Transactions, constraints, RLS, mature backup/restore |
| Original files, normalized artifacts, exports | Encrypted object storage | Durable, versioned, inexpensive binary storage |
| Full-text and metadata retrieval | Managed search index | Lexical search, filters, facets |
| Semantic retrieval | Vector-capable index | Embedding similarity with tenant/ACL filters |
| Analytics facts and aggregates | PostgreSQL initially; warehouse later | Start simple; separate heavy analytics path when needed |
| Immutable audit events | Append-only store plus archive | Tamper evidence, retention, export |
| Cache and rate limits | Redis-compatible cache | Low-latency ephemeral state |

## 2. Core entities

### Identity and tenancy

- `tenants`: `id`, `slug`, `name`, `status`, `plan`, `region`, `retention_policy_id`, `created_at`.
- `workspaces`: `id`, `tenant_id`, `name`, `status`, `default_currency`, `created_at`.
- `users`: `id`, external identity subject, email, status, timestamps.
- `memberships`: `id`, `tenant_id`, `workspace_id`, `user_id`, role, status, timestamps.
- `roles` and `permissions`: versioned authorization catalog.
- `groups` and `group_memberships`: optional group-based access for documents and analytics.

### Documents and ingestion

- `documents`: `id`, `tenant_id`, `workspace_id`, title, type, classification, owner, status, retention_until, created_at.
- `document_versions`: `id`, `document_id`, object URI, checksum, size, parser_version, malware_status, created_at.
- `document_acl`: document/version scope, principal type/id, permission, grant source, timestamps.
- `ingestion_jobs`: job ID, document version, stage, status, attempt count, error code, timestamps.
- `chunks`: `id`, tenant/workspace/document/version IDs, ordinal, page/sheet/row provenance, text hash, token count, classification.
- `index_records`: chunk ID, lexical index ID, vector index ID, index version, status.

### Financial analytics

- `source_systems`: connector metadata and credential reference.
- `import_batches`: source, tenant, checksum, period, status, row counts, timestamps.
- `entities`, `accounts`, `cost_centers`, `currencies`, `scenarios`, `periods`: canonical dimensions.
- `financial_facts`: tenant, dimensions, amount, currency, source record reference, effective period, load batch.
- `metric_definitions`: formula/DSL, dimensions, unit, version, status, approver, effective_from.
- `metric_values`: materialized value, definition version, dimensions, freshness timestamp, lineage.

### AI and audit

- `conversations`, `messages`, `retrieval_runs`, `citations`, `agent_runs`, `agent_steps`, `tool_calls`.
- `prompts`: template, version, model policy, approval status.
- `audit_events`: event type, actor, tenant, resource, request ID, result, integrity hash, timestamp.
- `usage_events`: tokens, storage, retrievals, agent runtime, cost estimate, tenant, timestamp.
- `deletion_requests`, `export_requests`, `consent_records`, `policy_versions`.

## 3. Relationships and constraints

- Every tenant-owned table has a non-null `tenant_id`, even if derivable through a parent.
- Foreign keys must not allow a child row to reference a parent from another tenant. Use composite foreign keys or trigger checks where appropriate.
- `tenant_id + external_id` is unique for imported records.
- Document version checksum is unique per tenant to support deduplication.
- Metric definition versions are immutable after approval; superseding creates a new version.
- Audit events are append-only; application roles cannot update/delete them.
- Soft deletion is used for user-visible records; physical purge follows retention policy and legal hold rules.

## 4. Tenant isolation controls

1. Application derives `tenant_id` from verified membership, never from an untrusted query parameter alone.
2. PostgreSQL session variables are set per transaction and enforced with RLS policies.
3. Search/vector filters require tenant and authorization claims in the same request.
4. Object storage prefixes and bucket policies prevent cross-tenant reads.
5. Support access uses time-bound break-glass roles, customer approval where required, and full audit events.
6. Automated tests attempt cross-tenant reads, writes, exports, cache collisions, and citation leakage.

## 5. Suggested indexes

- B-tree: `(tenant_id, status)`, `(tenant_id, created_at)`, `(tenant_id, workspace_id, period_id)`.
- Unique: `(tenant_id, slug)`, `(tenant_id, checksum)`, `(tenant_id, external_id, source_system_id)`.
- Partial: active memberships, searchable documents, approved metric definitions.
- Search/vector: tenant, workspace, document status, ACL principal, language, classification, parser version.

## 6. Retention and deletion

A deletion request creates a durable workflow that marks records pending deletion, removes search/vector copies, deletes or tombstones object versions, purges derived caches, and retains legally required audit evidence. The workflow must be idempotent and report residuals. Legal holds suspend destructive steps.

## 7. Backup and recovery

- PostgreSQL point-in-time recovery and daily snapshots.
- Object storage versioning, lifecycle rules, and cross-region replication where required.
- Search/vector indexes are rebuildable from canonical chunks and metadata; they are not the sole system of record.
- Quarterly restore drills for MVP, with evidence attached to the operational review.

## 8. Open decisions

- PostgreSQL-only analytics versus early warehouse adoption.
- Search engine and vector index vendor.
- Whether high-regulation tenants require dedicated databases.
- Customer-managed keys and key hierarchy.
- Exact financial fact grain and chart-of-accounts mapping.
