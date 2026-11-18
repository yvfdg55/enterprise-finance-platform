# EnterpriseMind AI Backend — Phase 1–3

This directory contains the FastAPI foundation, tenant-aware PostgreSQL schema, and Phase 3 document ingestion engine.

## Supported languages / اللغات المدعومة

The API supports Arabic (`ar`) and English (`en`) for health and error messages. Set `DEFAULT_LANGUAGE=en` or `DEFAULT_LANGUAGE=ar`, and override a request with `Accept-Language: ar` or `Accept-Language: en`.

يدعم الـ API اللغتين العربية (`ar`) والإنجليزية (`en`) لرسائل الصحة والأخطاء. يمكن ضبط اللغة الافتراضية عبر `DEFAULT_LANGUAGE`، أو تغييرها لكل طلب باستخدام ترويسة `Accept-Language`.

## Quick start with Docker Compose

From the repository root:

```bash
cp .env.example .env
# Change the development placeholders if needed; never commit .env.
docker compose up --build
```

The API will be available at `http://localhost:8000`. The local services are PostgreSQL on `5432`, Qdrant on `6333`, and Redis on `6379`.

Check the endpoints:

```bash
curl http://localhost:8000/health
curl http://localhost:8000/health/live
curl http://localhost:8000/health/ready
curl -H 'Accept-Language: ar' http://localhost:8000/health
```

`/health/ready` verifies PostgreSQL, Qdrant, and Redis. It returns HTTP 503 until all required dependencies are reachable.

## Local Python setup

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
cp .env.example .env
uvicorn app.main:app --reload --port 8000
```

Run tests:

```bash
cd backend
pytest
```

The tests mock external health checks and use SQLite for relational tests. For a real readiness check and PostgreSQL RLS test, start the Compose services and set `TEST_DATABASE_URL`.

## Database migrations and seed data

Alembic is configured for async PostgreSQL:

```bash
cd backend
alembic upgrade head
```

Phase 2 adds tenants, users, roles, permissions, departments, documents, processing jobs, financial entities, audit logs, agents, model configurations, subscription plans, and usage records. Phase 3 adds extracted document elements and ingestion lifecycle fields. See [the schema design](../docs/DATABASE_SCHEMA.md) for authorization, RLS, deletion policies, and tenant isolation.

Create synthetic demo data only in a development database:

```bash
PYTHONPATH=. python -m app.database.seed
```

The seed uses `.example` addresses, synthetic references, and placeholder object URIs. It contains no real credentials or customer data.

## Phase 3 document ingestion

The ingestion API accepts PDF, DOCX, XLSX, and CSV files through `POST /documents/upload`. It enforces a size limit, safe filename, extension and content signature checks, SHA-256 checksums, malware scanning, tenant-scoped object keys, idempotency, versioning, and background parsing.

```bash
curl -X POST http://localhost:8000/documents/upload \
  -H "X-Tenant-Id: <tenant-uuid>" \
  -H "Idempotency-Key: monthly-pack-2026-01" \
  -F "file=@samples/monthly-pack.pdf"
```

Use `GET /documents/{document_id}/processing-status` to track the job and `GET /documents/{document_id}/elements` to retrieve extracted elements with page/sheet/row provenance. Set `MALWARE_SCANNER=clamav` to require the ClamAV adapter; local development defaults to the explicitly named `noop` scanner and must not be used as a production security control.

For a multi-process deployment, set `INGESTION_QUEUE_BACKEND=redis` and run one or more worker processes:

```bash
PYTHONPATH=. python -m app.ingestion.worker
```

The default `memory` queue is convenient for local development and tests. Redis mode makes enqueueing durable across API replicas and allows horizontal worker scaling.

PDFs with no extractable text are rendered page-by-page and passed to the configured OCR provider. PaddleOCR is an optional deployment dependency; the default provider records the page as scanned and produces no text until OCR is installed/configured. This prevents silently treating an image-only PDF as an empty valid document.

## Environment and security

No credentials are stored in source control. Use `.env` locally (it is ignored by Git) or a secret manager in deployment. The committed `.env.example` files contain placeholders only. Replace development passwords and configure TLS, managed secrets, restricted network access, and a real malware scanner before any shared or production environment.
