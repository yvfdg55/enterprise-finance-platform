# EnterpriseMind AI — API Specification

**Status:** Contract draft for review; OpenAPI generation is implementation-phase work.  
**Base path:** `/v1`  
**Format:** JSON over HTTPS; streaming chat uses Server-Sent Events (SSE).

## 1. Conventions

- Authentication: `Authorization: Bearer <OIDC access token>`.
- Required headers: `X-Request-Id`; mutating requests should include `Idempotency-Key`.
- Tenant is resolved from the authenticated membership and optional workspace context; client-provided `tenant_id` is never authoritative.
- Errors use `{ "error": { "code": "...", "message": "...", "request_id": "...", "details": {} } }`.
- Pagination uses opaque `cursor` and `limit`.
- Timestamps are ISO-8601 UTC. Money values include amount, currency, and scale.

## 2. Identity and tenancy

### `GET /me`
Returns the authenticated user and memberships.

### `GET /workspaces`
Lists workspaces visible to the caller.

### `POST /workspaces`
Creates a workspace; tenant-admin permission required.

Request: `{ "name": "FP&A", "default_currency": "USD" }`

### `POST /memberships/invitations`
Invites a user to a tenant/workspace with an approved role.

## 3. Documents

### `POST /documents/upload-init`
Creates an upload session and presigned object URL.

Request: `{ "workspace_id": "ws_123", "filename": "q3-report.pdf", "content_type": "application/pdf", "size_bytes": 1200000, "sha256": "..." }`

Response: `{ "document_id": "doc_123", "version_id": "ver_1", "upload_url": "...", "expires_at": "..." }`

### `POST /documents/{document_id}/complete`
Confirms upload and queues ingestion. Requires checksum match.

### `GET /documents/{document_id}`
Returns metadata, ACL summary, retention state, and processing status.

### `GET /documents/{document_id}/processing-events`
Returns stage-level status and retry-safe error information.

### `DELETE /documents/{document_id}`
Creates a deletion request; does not immediately bypass retention or legal hold.

## 4. Search and RAG

### `POST /search`
Request:

```json
{
  "workspace_id": "ws_123",
  "query": "What drove the Q3 gross margin decline?",
  "filters": {"period": "2026-Q3", "document_types": ["pdf", "xlsx"]},
  "top_k": 10
}
```

Response includes authorized hits only:

```json
{
  "results": [
    {"chunk_id":"chk_1","title":"Q3 pack","snippet":"...","page":4,"score":0.91,"document_id":"doc_123"}
  ],
  "retrieval_run_id":"rr_123"
}
```

### `POST /conversations`
Creates a conversation with workspace context and retention preference.

### `POST /conversations/{conversation_id}/messages`
Adds a user message and returns a run ID. Supports `response_mode: "json" | "stream"`.

### `GET /conversations/{conversation_id}/runs/{run_id}`
Returns status, answer, citations, evidence gap, model metadata, and usage.

SSE events: `run.started`, `retrieval.completed`, `citation.added`, `token`, `warning`, `run.completed`, `run.failed`.

## 5. Financial analytics

### `GET /metrics`
Lists approved metric definitions visible to the user.

### `POST /metrics/query`
Request:

```json
{
  "metric_id":"gross_margin",
  "metric_version":3,
  "dimensions":{"entity":"all","scenario":"actual"},
  "period":{"from":"2026-01","to":"2026-09"},
  "currency":"USD"
}
```

Response includes values, freshness, lineage, and definition metadata.

### `POST /analytics/variance`
Computes deterministic variance between actual and comparison scenario/period. Returns absolute and percentage variance, driver dimensions, data freshness, and source lineage.

## 6. Agents

### `POST /agent-runs`
Starts an approved agent type: `document_analyst`, `variance_analyst`, `close_coordinator`, or `policy_assistant`.

Request: `{ "agent_type":"variance_analyst", "input":{...}, "approval_mode":"human_required" }`

### `GET /agent-runs/{run_id}`
Returns state-machine status, plan, tool calls, citations, approvals, and output.

### `POST /agent-runs/{run_id}/approve`
Approves a specific pending step. Approval is scoped to the displayed action hash and expires.

## 7. Administration and audit

### `GET /audit-events`
Filters by event type, actor, resource, date range, and result. Export requires elevated permission.

### `GET /usage`
Returns tenant-scoped storage, tokens, retrievals, and agent runtime.

### `POST /exports`
Creates a scoped evidence or tenant-data export with an expiring download link.

## 8. Error codes

`AUTH_REQUIRED`, `FORBIDDEN`, `TENANT_CONTEXT_REQUIRED`, `NOT_FOUND`, `VALIDATION_ERROR`, `IDEMPOTENCY_CONFLICT`, `QUOTA_EXCEEDED`, `DOCUMENT_UNSAFE`, `INGESTION_FAILED`, `EVIDENCE_INSUFFICIENT`, `MODEL_UNAVAILABLE`, `TOOL_NOT_ALLOWED`, `APPROVAL_REQUIRED`, `RETENTION_HOLD`, and `RATE_LIMITED`.

## 9. API security and compatibility

Apply per-tenant rate limits, request body limits, schema validation, output redaction, and audit events. Use additive changes where possible; breaking changes require `/v2` or a documented migration. Never expose raw object-store credentials, internal stack traces, hidden prompts, or unauthorized citation metadata.

## 10. Open decisions

- REST-only versus GraphQL for analytics exploration.
- SSE versus WebSocket for streaming.
- Public API availability and customer-issued API keys.
- Exact pagination, filtering, and bulk import limits.
- OpenAPI version and generated SDK policy.
