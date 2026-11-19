from __future__ import annotations

import asyncio
from datetime import datetime, timezone
from pathlib import Path
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.config import Settings, get_settings
from app.ingestion.classification import classify_document
from app.ingestion.parsers import parser_registry
from app.ingestion.scanning import MalwareScanError, get_malware_scanner
from app.ingestion.storage import ObjectStorage, get_object_storage
from app.ingestion.validation import ValidatedUpload, validate_upload
from app.models import Document, DocumentElement, DocumentEmbedding, DocumentProcessingJob, DocumentVersion


class IngestionError(RuntimeError):
    pass


class IngestionService:
    def __init__(self, session_factory: async_sessionmaker[AsyncSession], storage: ObjectStorage | None = None, settings: Settings | None = None, vector_index: object | None = None) -> None:
        self.session_factory = session_factory
        self.settings = settings or get_settings()
        self.storage = storage or get_object_storage(self.settings)
        self.scanner = get_malware_scanner(self.settings)
        self.parsers = parser_registry()
        self.vector_index = vector_index

    async def create_upload(self, tenant_id: UUID, filename: str, content_type: str | None, data: bytes, idempotency_key: str, owner_id: UUID | None = None, document_id: UUID | None = None) -> tuple[Document, DocumentVersion, DocumentProcessingJob, bool]:
        validated = validate_upload(filename, content_type, data, self.settings.upload_max_size_bytes)
        if not idempotency_key or len(idempotency_key) > 255:
            raise IngestionError('invalid_idempotency_key')
        scan = self.scanner.scan(data)
        if not scan.clean:
            raise IngestionError(f'malware_detected:{scan.signature or "unknown"}')
        async with self.session_factory() as session:
            existing = (await session.scalars(select(DocumentProcessingJob).where(DocumentProcessingJob.tenant_id == tenant_id, DocumentProcessingJob.idempotency_key == idempotency_key))).first()
            if existing:
                version = await session.get(DocumentVersion, existing.document_version_id)
                document = await session.get(Document, version.document_id) if version else None
                if not version or not document:
                    raise IngestionError('idempotency_record_incomplete')
                return document, version, existing, True
            document = await session.get(Document, document_id) if document_id else None
            if document and document.tenant_id != tenant_id:
                raise IngestionError('document_not_found')
            if document is None:
                document = Document(tenant_id=tenant_id, owner_id=owner_id, title=validated.filename, document_type=validated.extension.lstrip('.'), status='pending', classification='pending')
                session.add(document)
                await session.flush()
            else:
                document.title = validated.filename
                document.document_type = validated.extension.lstrip('.')
                document.status = 'pending'
                document.classification = 'pending'
            latest = await session.scalar(select(func.max(DocumentVersion.version_number)).where(DocumentVersion.document_id == document.id))
            version_number = (latest or 0) + 1
            object_key = f'tenant/{tenant_id}/document/{document.id}/version/{version_number}/{validated.filename}'
            object_uri = self.storage.put(object_key, data, validated.content_type)
            version = DocumentVersion(tenant_id=tenant_id, document_id=document.id, version_number=version_number, object_uri=object_uri, checksum_sha256=validated.checksum_sha256, size_bytes=validated.size_bytes, status='uploaded', parser_version='pending')
            session.add(version)
            await session.flush()
            job = DocumentProcessingJob(tenant_id=tenant_id, document_version_id=version.id, stage='uploaded', status='queued', idempotency_key=idempotency_key)
            session.add(job)
            await session.commit()
            return document, version, job, False

    async def process_job(self, job_id: UUID) -> None:
        async with self.session_factory() as session:
            job = await session.get(DocumentProcessingJob, job_id)
            if not job or job.status == 'completed':
                return
            job.status = 'processing'
            job.stage = 'extracting'
            job.attempt_count += 1
            job.started_at = datetime.now(timezone.utc)
            await session.commit()
            try:
                version = await session.get(DocumentVersion, job.document_version_id)
                if not version:
                    raise IngestionError('document_version_not_found')
                document = await session.get(Document, version.document_id)
                if not document:
                    raise IngestionError('document_not_found')
                data = self._read_object(version.object_uri)
                parser = self.parsers.get(f'.{document.document_type.lower()}')
                if not parser:
                    raise IngestionError('parser_not_found')
                result = await asyncio.to_thread(parser.parse, data, document.title)
                job.stage = 'persisting_elements'
                persisted_elements = [
                    DocumentElement(
                        tenant_id=job.tenant_id,
                        document_version_id=version.id,
                        element_index=element.element_index,
                        element_type=element.element_type,
                        content=element.content,
                        page_number=element.page_number,
                        sheet_name=element.sheet_name,
                        row_number=element.row_number,
                        column_name=element.column_name,
                        provenance=element.provenance,
                    ) for element in result.elements
                ]
                session.add_all(persisted_elements)
                document.detected_language = result.detected_language
                document.classification = classify_document(document.title, ' '.join(element.content for element in result.elements))
                document.document_metadata = {**result.metadata, 'element_count': len(result.elements), 'checksum_sha256': version.checksum_sha256}
                document.status = 'searchable'
                version.status = 'indexed'
                version.parser_version = str(result.metadata.get('parser', 'unknown'))
                job.stage = 'completed'
                job.status = 'completed'
                job.completed_at = datetime.now(timezone.utc)
                job.error_code = None
                job.error_message = None
                await session.commit()
                # Index only after the relational transaction succeeds. The hook is
                # optional so deployments can run ingestion without model weights.
                if self.vector_index and persisted_elements:
                    await self.vector_index.index_elements(
                        tenant_id=job.tenant_id, document_id=document.id,
                        document_version_id=version.id, elements=persisted_elements,
                        document_name=document.title, language=document.detected_language,
                    )
                    for element in persisted_elements:
                        session.add(DocumentEmbedding(
                            tenant_id=job.tenant_id, document_element_id=element.id,
                            embedding_model=self.vector_index.embedder.settings.model_name,
                            embedding_revision=self.vector_index.embedder.settings.revision,
                            embedding_version=self.vector_index.embedder.settings.version,
                            dimension=self.vector_index.embedder.dimension,
                            normalized=self.vector_index.embedder.settings.normalize,
                            qdrant_point_id=self.vector_index._point_id(
                                job.tenant_id, element.id, self.vector_index.embedder.settings.version,
                            ),
                            indexed_at=datetime.now(timezone.utc), status='indexed',
                        ))
                    await session.commit()
            except Exception as exc:
                await session.rollback()
                retry = await session.get(DocumentProcessingJob, job_id)
                if retry:
                    retry.status = 'queued' if retry.attempt_count < self.settings.ingestion_max_retries else 'failed'
                    retry.stage = 'retrying' if retry.status == 'queued' else 'failed'
                    retry.error_code = type(exc).__name__
                    retry.error_message = str(exc)[:1000]
                    retry.next_attempt_at = datetime.now(timezone.utc)
                    await session.commit()
                if isinstance(exc, MalwareScanError):
                    raise

    def _read_object(self, object_uri: str) -> bytes:
        if object_uri.startswith('file://'):
            return Path(object_uri.removeprefix('file://')).read_bytes()
        if object_uri.startswith('s3://'):
            return self.storage.get(object_uri.removeprefix('s3://').split('/', 1)[1])
        return self.storage.get(object_uri)
