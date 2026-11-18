# EnterpriseMind AI — Infrastructure Cost Estimation

**Status:** Directional planning estimate, not a vendor quote.  
**Currency:** USD/month, before taxes, support plans, enterprise discounts, and customer-specific compliance premiums.

## 1. Explicit assumptions

### Pilot baseline

- 5 tenants, 250 active users, 1,000 monthly active users across the product.
- 100,000 source documents/month; average 2 MB original; 200 pages/document equivalent.
- 5 million normalized chunks indexed over time; 1 million new chunks/month.
- 20,000 RAG questions/month; average 6,000 input tokens and 800 output tokens.
- 10,000 financial analytics queries/month.
- 2 TB object storage including versions, normalized artifacts, and exports.
- Managed PostgreSQL with 4 vCPU/16 GB baseline, daily snapshots and PITR.
- Managed queue, Redis, search/vector service, container runtime, monitoring, KMS/secrets.
- One primary cloud region, single production environment plus lower-cost staging.

### Growth scenario

- 50 tenants, 2,500 users, 500,000 monthly documents, 100,000 RAG questions/month, 10 TB object storage, 10 million chunks, and higher availability requirements.

Prices vary materially by cloud, region, indexing strategy, model, and reserved capacity. Validate with provider calculators during Phase 1.

## 2. Monthly estimate

| Cost center | Pilot low | Pilot high | Growth low | Growth high | Notes |
|---|---:|---:|---:|---:|---|
| Containers / API / workers | 180 | 450 | 800 | 2,000 | Autoscaling and worker concurrency |
| PostgreSQL | 180 | 500 | 700 | 2,000 | HA, storage, PITR |
| Object storage and requests | 60 | 180 | 250 | 900 | Versions and lifecycle matter |
| Search/vector index | 250 | 900 | 1,200 | 5,000 | Dominated by replicas and vector size |
| Queue, cache, networking | 100 | 300 | 400 | 1,500 | Egress can change this materially |
| OCR/parser services | 100 | 600 | 600 | 3,000 | Depends on pages and vendor |
| Embeddings | 50 | 300 | 250 | 1,500 | Batch pricing/model dependent |
| LLM inference | 300 | 2,500 | 1,500 | 12,000 | Biggest uncertainty; cache and routing matter |
| Observability and SIEM | 100 | 500 | 500 | 2,500 | Log volume and retention |
| KMS/secrets/WAF/email | 75 | 250 | 250 | 900 | Managed control-plane services |
| Backups/DR/replication | 100 | 400 | 500 | 2,500 | Region and retention dependent |
| **Estimated total** | **1,495** | **6,880** | **6,950** | **33,800** | Excludes people and licenses |

## 3. One-time / non-infrastructure costs

- Security assessment and penetration testing: budget separately.
- Enterprise identity, ERP connectors, OCR contracts, and premium support may add fixed annual fees.
- Engineering, product, finance-domain review, compliance, and customer onboarding are not included.

## 4. Unit economics to track

- Cost per successfully indexed document.
- Cost per million indexed chunks.
- Cost per grounded question and per 1,000 output tokens.
- Storage cost per retained tenant-month.
- Ingestion retry and quarantine rate.
- Percentage of answers served from cache or deterministic analytics.
- Gross margin by tenant tier and isolation tier.

## 5. Cost controls

1. Enforce per-tenant quotas and soft/hard budget alerts.
2. Use batch embeddings and deduplicate by content hash.
3. Cache safe retrieval and metric results with short, policy-aware TTLs.
4. Route simple classification/extraction to lower-cost models.
5. Truncate and summarize context only after preserving citation coverage.
6. Apply object lifecycle policies and explicit export expiration.
7. Scale workers on queue age and use priority classes.
8. Separate staging and development retention from production.

## 6. Sensitivity analysis

The LLM estimate can vary by more than 10× depending on model, context length, repeated conversations, and output verbosity. Search/vector costs can dominate when each chunk stores large vectors and replicas. OCR can dominate for scanned PDFs. Treat the high estimate as a planning ceiling, instrument real usage from the first pilot, and revisit packaging after 30 days of representative traffic.

## 7. Unresolved decisions

Primary cloud and region, model provider and price tier, vector/search technology, OCR vendor, HA level, compliance retention, customer-managed keys, and whether regulated tenants pay for dedicated infrastructure.
