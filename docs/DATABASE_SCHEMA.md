# EnterpriseMind AI — PostgreSQL Database Schema

## Scope

Phase 2 introduces a tenant-aware relational foundation for EnterpriseMind AI. The schema is implemented in `backend/app/models/entities.py` and created by Alembic revisions `20261118_0002_enterprise_schema.py` and `20261118_0003_document_ingestion.py`.

## Entity inventory

| Entity | Purpose | Tenant scope |
|---|---|---|
| `tenants` | Customer organization and configuration | Root |
| `users` | Tenant identities and locale | Yes |
| `roles` / `permissions` / `role_permissions` | Secure authorization catalog | Roles tenant-scoped; permissions global |
| `departments` / `user_department_memberships` | Organizational access grouping | Yes |
| `documents` / `document_versions` / `document_processing_jobs` | Source files and ingestion lifecycle | Yes |
| `document_elements` | Normalized extracted content with provenance | Yes |
| `customers` / `employees` / `products` | Finance master data | Yes |
| `financial_transactions` / `sales_records` | Financial facts and sales activity | Yes |
| `audit_logs` | Append-only security and business activity trail | Yes |
| `agent_executions` / `model_configurations` | Governed AI execution metadata | Yes |
| `subscription_plans` / `usage_records` | Commercial plan catalog and metering | Plans global; usage tenant-scoped |

Every business table uses a UUID primary key except the composite association key on `role_permissions`. All entities include `created_at` and `updated_at` through `TimestampMixin`; association rows also receive timestamps for auditability.

## Authorization model

A user belongs to exactly one tenant in the Phase 2 baseline and has one tenant-scoped role. A role is a named bundle of global permission codes, such as `documents.read`, `analytics.read`, `agents.run`, and `audit.read`. Departments provide a second organizational boundary and are represented by `user_department_memberships`; they do not replace role authorization.

The authorization decision is the intersection of identity status, tenant membership, role permission, resource tenant ownership, and—where introduced later—department/resource policy. System roles are seeded per tenant rather than shared across tenants, which avoids a global role becoming an accidental cross-tenant capability.

## Tenant isolation

The application derives the tenant from the authenticated identity and never trusts a free-form client `tenant_id`. All tenant-scoped tables have a non-null `tenant_id` and indexes beginning with that column. Foreign keys prevent orphaned resources and cascade deletion only within the owning tenant. Sensitive references use `SET NULL` when retaining an audit or financial event is more important than preserving the deleted user/customer.

On PostgreSQL, migration `20261118_0002` enables and forces Row-Level Security on tenant-scoped tables, and `20261118_0003` extends it to extracted elements. Each policy compares `tenant_id` to `NULLIF(current_setting('app.tenant_id', true), '')::uuid`, and applies the same predicate to inserts and updates. The request transaction must set `SET LOCAL app.tenant_id = '<verified-tenant-uuid>'` before accessing tenant data. If the setting is missing, the policy matches no rows. Application roles must not own the tables or have `BYPASSRLS`.

The RLS layer is defense in depth, not a substitute for service authorization. Search indexes, object storage prefixes, caches, exports, and background jobs must carry the same tenant context.

## Deletion policies

Deleting a tenant cascades its owned operational data. Deleting a user sets owner/actor references to null so documents and audit history remain. Deleting a document cascades versions, processing jobs, and extracted elements. Deleting customers, employees, or products nulls references in historical transactions and sales records. Subscription plans are deactivated rather than deleted when usage history refers to them. Audit logs should be physically immutable in production through database permissions and archival controls.

## Document ingestion and provenance

`document_elements` is the canonical normalized representation produced by parsers. Each row references a `document_version_id` and `tenant_id`, stores extracted content, and preserves page, sheet, row, column, and parser-specific provenance JSON. This makes source citations possible without guessing where content originated. `documents.detected_language` and `documents.metadata` store document-level classification and parser metadata.

`document_processing_jobs` is idempotent per `(tenant_id, idempotency_key)`. Its status machine is `queued → processing → extracting → persisting_elements → completed`; failures record an error code/message and either return to `queued` or become `failed` after the configured retry limit. Object storage keys are tenant-scoped and versions are never overwritten. Image-only PDFs are marked with scanned-page metadata and are routed through the configured OCR provider rather than being treated as empty text documents.

## Validation and transaction safety

Database constraints enforce unique tenant-local emails, department codes, customer references, employee numbers, product SKUs, document version numbers, model names, and ingestion idempotency keys. Financial transaction amounts cannot be zero; product prices and usage quantities cannot be negative. Service workflows should create a source record, job/outbox event, and audit event in one transaction where possible; retries must use stable external references or idempotency keys.

The initial migration uses `Base.metadata.create_all` as a reviewed bootstrap because the schema is introduced as one complete baseline. Future migrations use explicit, reviewed operations. Phase 3 migration `20261118_0003` is defensive and detects fields/tables that may already exist when the dynamic Phase 2 baseline is applied from scratch.

## Synthetic seed data

Run from `backend/` after migrations:

```bash
PYTHONPATH=. python -m app.database.seed
```

The seed is deterministic by business slugs and uses `*.example` addresses, synthetic object URIs, and placeholder checksums. It creates two isolated tenants, roles, permissions, departments, users, master data, a document/version, a model configuration, a sale, a transaction, an audit event, and usage data. It contains no credentials or real customer information.

## Verification checklist

- [ ] `alembic upgrade head` succeeds against PostgreSQL.
- [ ] `alembic downgrade 20261118_0001` removes the Phase 2 schema.
- [ ] `alembic upgrade head` includes Phase 3 extracted-element tables.
- [ ] PostgreSQL RLS is enabled and forced for every tenant-scoped table.
- [ ] `SET LOCAL app.tenant_id` allows only matching tenant rows.
- [ ] Cross-tenant foreign-key references fail or are rejected by service validation.
- [ ] Duplicate tenant-local business keys and idempotency keys fail safely.
- [ ] Backups and restore tests include RLS policies and grants.
