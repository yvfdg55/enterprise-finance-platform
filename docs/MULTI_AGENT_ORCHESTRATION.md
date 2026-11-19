# Phase 7 — Controlled Multi-Agent Orchestration

## Workflow

The workflow is implemented with LangGraph `StateGraph`:

```text
START -> Manager -> [Financial | Legal | HR | Sales | Research] -> Evidence Validator -> END
```

The manager performs deterministic keyword classification and selects only the necessary domain agents. Selected read-only agents fan out in parallel when a request requires multiple domains. The state uses reducers for parallel outputs and includes a `MemorySaver` checkpoint. A production deployment can replace it with a durable LangGraph checkpointer without changing agent contracts.

The endpoint is:

```http
POST /api/v1/agents/analyze
X-Tenant-Id: <tenant UUID>
```

A financial request includes `start_date`, `end_date`, and `currency`. The financial agent invokes only `financial.analytics`, which delegates to the deterministic Phase 6 engine. The resulting report includes calculation provenance and is converted into evidence items. The LLM is not used for arithmetic.

## Agent boundaries

Each agent has explicit system instructions, a typed `AgentRequest`, a typed `AgentOutput`, an allowlisted tool set, a permission name, a timeout, and a bounded retry count. Agents receive a `ToolRegistry`, never a SQLAlchemy session or unrestricted database client. The registry checks agent/tool compatibility, required permission, and approval tokens for consequential tools. Agent-generated text cannot change the permission set or bypass tenant checks.

The current allowlist is:

| Agent | Tool | Permission |
| --- | --- | --- |
| Financial | `financial.analytics` | `analytics:read` |
| Legal, HR, Sales, Research | `evidence.search` | `evidence:read` |
| Manager only | `consequential.action` | `action:execute` plus human approval |

The API currently derives `analytics:read` from the authenticated API boundary placeholder. Production authentication must replace this with verified JWT/RBAC claims; permissions must never be accepted from request text or an untrusted body.

## Evidence validation

The Evidence Validator rejects failed or insufficient agent outputs, outputs without evidence, evidence whose tenant does not match the request, and evidence without provenance. The final report includes accepted findings, accepted evidence, rejected agent names, and a structured execution log. This is a fail-closed boundary before any report is returned.

Execution logs capture agent status, attempt count, timeout, duration, tenant, errors, manager routing, and validator decisions. Consequential tools fail with `HumanApprovalRequired` unless an approval token is supplied.

## Tests

`backend/tests/test_agents.py` covers deterministic routing, permission enforcement, human approval, financial workflow execution, wrong-tenant evidence rejection, checkpoint-compatible graph compilation, and structured validation. The production tool registry can be extended with domain-specific adapters while preserving the same schemas and boundaries.
