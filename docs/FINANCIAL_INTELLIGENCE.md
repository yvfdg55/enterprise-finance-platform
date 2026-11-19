# Phase 6 — Financial Intelligence

## API

```http
POST /api/v1/analytics/financial
X-Tenant-Id: <tenant UUID>
Content-Type: application/json

{
  "start_date": "2026-01-01",
  "end_date": "2026-03-31",
  "currency": "USD",
  "grain": "quarterly"
}
```

The same structured report is available at `GET /api/v1/analytics/financial/reports` with `start_date`, `end_date`, `currency`, and `grain` query parameters. Every request requires `X-Tenant-Id`.

## Deterministic calculation policy

The engine uses only `financial_transactions` rows whose tenant matches the request, currency matches exactly, date falls in the inclusive requested range, and status is one of `posted`, `settled`, or `completed`. Dates are validated before querying. Amounts remain `Decimal` values throughout the calculation and are serialized as strings to avoid JSON floating-point loss.

Revenue types are `revenue`, `sale`, `income`, and `cash_in`; only positive amounts count as revenue. Expense types are `expense`, `cost`, `operating_expense`, and `cash_out`; expenses use `ABS(amount)`. Net profit is revenue minus expenses. Profit margin is `(revenue - expenses) / revenue * 100`, with zero returned when revenue is zero. Cash flow is the sum of all posted transaction amounts, preserving their sign.

The classification policy is explicit in the response. Unknown transaction types remain in transaction aggregation and cash flow but do not silently become revenue or expenses. Currency mismatches are excluded by the parameterized currency predicate rather than converted without a configured FX source. Missing periods return zero metrics with `missing_data=true`.

Department comparisons use the tenant-scoped `employees` and `departments` tables. Monthly and quarterly comparisons group transaction dates deterministically. Anomaly detection uses a population standard deviation over absolute transaction amounts and returns transactions whose z-score exceeds the requested threshold.

Every metric includes calculation provenance: function, tenant, period, currency, source table, formula, record count, and generation timestamp. The service performs SELECT-only access; production deployments should point the service at a PostgreSQL role with SELECT privileges only through the database connection configuration.

## RAG integration

`FinancialAnalyticsEngine.to_rag_context()` produces a deterministic analytical context containing the calculated values. It is intended as trusted context for an explanatory RAG/LLM layer. An LLM may explain the result, but must not recalculate or overwrite the values; the original structured report and provenance remain authoritative.
