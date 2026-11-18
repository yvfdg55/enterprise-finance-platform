from datetime import datetime
from io import BytesIO
from pathlib import Path

import fitz
import pytest
from sqlalchemy import select
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.core.config import Settings
from app.database.base import Base
from app.ingestion.service import IngestionService
from app.ingestion.storage import LocalObjectStorage
from app.models import Document, DocumentElement, Tenant


@pytest.fixture
async def ingestion_context(tmp_path: Path):
    engine = create_async_engine('sqlite+aiosqlite:///:memory:')
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(engine, expire_on_commit=False)
    async with session_factory() as session:
        tenant = Tenant(name='Ingestion Tenant', slug='ingestion-tenant', default_currency='USD')
        session.add(tenant)
        await session.commit()
        tenant_id = tenant.id
    settings = Settings(object_storage_backend='local', object_storage_root=str(tmp_path), malware_scanner='noop', ingestion_max_retries=2)
    service = IngestionService(session_factory, LocalObjectStorage(str(tmp_path)), settings)
    yield service, session_factory, tenant_id
    await engine.dispose()


def sample_pdf() -> bytes:
    pdf = fitz.open()
    page = pdf.new_page()
    page.insert_text((72, 72), 'Revenue report for January')
    return pdf.tobytes()


@pytest.mark.asyncio
async def test_upload_process_store_and_retrieve_elements(ingestion_context):
    service, session_factory, tenant_id = ingestion_context
    document, version, job, replay = await service.create_upload(tenant_id, 'january.pdf', 'application/pdf', sample_pdf(), 'jan-2026')
    assert replay is False
    assert job.status == 'queued'
    assert Path(version.object_uri.removeprefix('file://')).exists()
    await service.process_job(job.id)
    async with session_factory() as session:
        stored = await session.get(Document, document.id)
        elements = (await session.scalars(select(DocumentElement).where(DocumentElement.document_version_id == version.id))).all()
        assert stored.status == 'searchable'
        assert stored.detected_language == 'en'
        assert len(elements) == 1
        assert elements[0].page_number == 1
        assert elements[0].provenance['source'] == 'pdf_text'


@pytest.mark.asyncio
async def test_upload_is_idempotent(ingestion_context):
    service, _, tenant_id = ingestion_context
    first = await service.create_upload(tenant_id, 'january.csv', 'text/csv', b'Account,Amount\nRevenue,100\n', 'same-key')
    second = await service.create_upload(tenant_id, 'different-name.csv', 'text/csv', b'Account,Amount\nRevenue,100\n', 'same-key')
    assert first[2].id == second[2].id
    assert second[3] is True


@pytest.mark.asyncio
async def test_upload_creates_next_document_version(ingestion_context):
    service, _, tenant_id = ingestion_context
    first = await service.create_upload(tenant_id, 'january.pdf', 'application/pdf', sample_pdf(), 'version-1')
    second = await service.create_upload(tenant_id, 'january-revised.pdf', 'application/pdf', sample_pdf(), 'version-2', document_id=first[0].id)
    assert second[1].document_id == first[0].id
    assert second[1].version_number == 2
