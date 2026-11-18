# EnterpriseMind AI Backend — Phase 1

This directory contains the Phase 1 FastAPI foundation. It is intentionally limited to platform foundations, health checks, configuration, and integration-test scaffolding.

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

The initial tests mock external dependency checks so they can run without Docker. For a real readiness check, start the Compose services first.

## Database migrations

Alembic is configured for async PostgreSQL:

```bash
cd backend
alembic upgrade head
alembic revision -m "describe change"
```

The initial migration directory is intentionally empty because Phase 1 has not introduced domain tables yet. Future migrations must be reviewed before production deployment.

## Phase 2 database schema

Phase 2 adds the complete tenant-aware PostgreSQL schema. It includes tenants, users, roles, permissions, departments, documents and processing jobs, financial master data and transactions, sales, audit logs, agent executions, model configurations, subscription plans, and usage records. See [the schema design](../docs/DATABASE_SCHEMA.md) for the authorization model, deletion policies, indexes, and PostgreSQL Row-Level Security design.

Apply migrations from `backend/`:

```bash
alembic upgrade head
```

The migration enables and forces PostgreSQL RLS on tenant-scoped tables. After the authenticated service has authorized a request, set the transaction-local context with `set_tenant_context(session, tenant_id)`; do not accept a tenant ID from an untrusted client as the source of authorization.

Create synthetic demo data only in a development database:

```bash
PYTHONPATH=. python -m app.database.seed
```

The seed uses `.example` addresses, synthetic references, and placeholder object URIs. It contains no real credentials or customer data.

## Environment and security

No credentials are stored in source control. Use `.env` locally (it is ignored by Git) or a secret manager in deployment. The committed `.env.example` files contain placeholders only. Replace development passwords and configure TLS, managed secrets, and restricted network access before any shared environment.
