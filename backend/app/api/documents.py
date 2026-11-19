from __future__ import annotations

from uuid import UUID

from fastapi import APIRouter, File, Header, HTTPException, UploadFile, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import get_settings
from app.database.session import AsyncSessionLocal
from app.ingestion.queue import IngestionQueue, RedisIngestionQueue
from app.ingestion.service import IngestionError, IngestionService
from app.ingestion.validation import UploadValidationError
from app.models import Document, DocumentElement, DocumentProcessingJob, DocumentVersion
from app.api.semantic import vector_index

router = APIRouter(prefix='/documents', tags=['documents'])
settings = get_settings()
ingestion_service = IngestionService(AsyncSessionLocal, vector_index=vector_index)
ingestion_queue = RedisIngestionQueue(ingestion_service, settings) if settings.ingestion_queue_backend == 'redis' else IngestionQueue(ingestion_service)


def _tenant(value: str) -> UUID:
    try:
        return UUID(value)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail='invalid_tenant_id') from exc


@router.post('/upload', status_code=status.HTTP_202_ACCEPTED)
async def upload_document(
    file: UploadFile = File(...),
    x_tenant_id: str = Header(..., alias='X-Tenant-Id'),
    x_document_id: str | None = Header(default=None, alias='X-Document-Id'),
    idempotency_key: str | None = Header(default=None, alias='Idempotency-Key'),
):
    data = await file.read(settings.upload_max_size_bytes + 1)
    tenant_id = _tenant(x_tenant_id)
    document_id = None
    if x_document_id:
        try:
            document_id = UUID(x_document_id)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail='invalid_document_id') from exc
    key = idempotency_key or __import__('hashlib').sha256(data).hexdigest()
    try:
        document, version, job, existing = await ingestion_service.create_upload(tenant_id, file.filename or '', file.content_type, data, key, document_id=document_id)
    except UploadValidationError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except IngestionError as exc:
        code = str(exc)
        raise HTTPException(status_code=409 if code == 'invalid_idempotency_key' else 422, detail=code) from exc
    if not existing:
        enqueue_result = ingestion_queue.enqueue(job.id)
        if hasattr(enqueue_result, '__await__'):
            await enqueue_result
    return {'document_id': str(document.id), 'version_id': str(version.id), 'job_id': str(job.id), 'status': job.status, 'idempotent_replay': existing}


@router.get('/{document_id}/processing-status')
async def processing_status(document_id: UUID, x_tenant_id: str = Header(..., alias='X-Tenant-Id')):
    tenant_id = _tenant(x_tenant_id)
    async with AsyncSessionLocal() as session:
        document = (await session.scalars(select(Document).where(Document.id == document_id, Document.tenant_id == tenant_id))).first()
        if not document:
            raise HTTPException(status_code=404, detail='document_not_found')
        version = (await session.scalars(select(DocumentVersion).where(DocumentVersion.document_id == document.id).order_by(DocumentVersion.version_number.desc()))).first()
        job = (await session.scalars(select(DocumentProcessingJob).where(DocumentProcessingJob.document_version_id == version.id).order_by(DocumentProcessingJob.created_at.desc()))).first() if version else None
        return {'document_id': str(document.id), 'status': document.status, 'classification': document.classification, 'detected_language': document.detected_language, 'version': version.version_number if version else None, 'job': {'id': str(job.id), 'status': job.status, 'stage': job.stage, 'attempt_count': job.attempt_count, 'error_code': job.error_code} if job else None}


@router.get('/{document_id}/elements')
async def document_elements(document_id: UUID, x_tenant_id: str = Header(..., alias='X-Tenant-Id')):
    tenant_id = _tenant(x_tenant_id)
    async with AsyncSessionLocal() as session:
        document = (await session.scalars(select(Document).where(Document.id == document_id, Document.tenant_id == tenant_id))).first()
        if not document:
            raise HTTPException(status_code=404, detail='document_not_found')
        version = (await session.scalars(select(DocumentVersion).where(DocumentVersion.document_id == document.id).order_by(DocumentVersion.version_number.desc()))).first()
        if not version:
            return {'document_id': str(document.id), 'elements': []}
        elements = (await session.scalars(select(DocumentElement).where(DocumentElement.document_version_id == version.id, DocumentElement.tenant_id == tenant_id).order_by(DocumentElement.element_index))).all()
        return {'document_id': str(document.id), 'version': version.version_number, 'elements': [{'id': str(element.id), 'type': element.element_type, 'content': element.content, 'page': element.page_number, 'sheet': element.sheet_name, 'row': element.row_number, 'column': element.column_name, 'provenance': element.provenance} for element in elements]}
