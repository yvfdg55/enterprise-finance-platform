from __future__ import annotations

from uuid import UUID

from fastapi import APIRouter, Header, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy import select

from app.core.config import get_settings
from app.database.session import AsyncSessionLocal
from app.embeddings import EmbeddingSettings, HuggingFaceEmbedder
from app.models import Document, DocumentElement, DocumentVersion
from app.vector import VectorIndex
from qdrant_client import AsyncQdrantClient

settings = get_settings()
qdrant = AsyncQdrantClient(url=settings.qdrant_url, api_key=settings.qdrant_api_key)
embedder = HuggingFaceEmbedder(EmbeddingSettings(
    model_name=settings.embedding_model_name, revision=settings.embedding_model_revision,
    device=settings.embedding_device, batch_size=settings.embedding_batch_size,
    max_length=settings.embedding_max_length, normalize=settings.normalize_embeddings,
    version=settings.embedding_version,
))
vector_index = VectorIndex(qdrant, settings.qdrant_collection, embedder)
router = APIRouter(prefix='/semantic', tags=['semantic-search'])


class SearchRequest(BaseModel):
    query: str = Field(min_length=1, max_length=4000)
    limit: int = Field(default=10, ge=1, le=100)
    department_id: UUID | None = None
    embedding_version: str | None = None


@router.post('/search')
async def semantic_search(request: SearchRequest, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    hits = await vector_index.search(
        tenant_id=x_tenant_id, query=request.query, limit=request.limit,
        department_id=request.department_id, embedding_version=request.embedding_version,
    )
    return {'results': [{'point_id': hit.point_id, 'score': hit.score, 'payload': hit.payload} for hit in hits]}


@router.post('/documents/{document_id}/reindex')
async def reindex_document(document_id: UUID, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    async with AsyncSessionLocal() as session:
        document = (await session.scalars(select(Document).where(Document.id == document_id, Document.tenant_id == x_tenant_id))).first()
        if not document:
            raise HTTPException(status_code=404, detail='document_not_found')
        version = (await session.scalars(select(DocumentVersion).where(
            DocumentVersion.document_id == document_id, DocumentVersion.tenant_id == x_tenant_id
        ).order_by(DocumentVersion.version_number.desc()))).first()
        if not version:
            raise HTTPException(status_code=404, detail='document_version_not_found')
        elements = (await session.scalars(select(DocumentElement).where(
            DocumentElement.document_version_id == version.id, DocumentElement.tenant_id == x_tenant_id
        ).order_by(DocumentElement.element_index))).all()
        count = await vector_index.reindex_document(
            x_tenant_id, document_id, version.id, elements,
            document_name=document.title, language=document.detected_language,
        )
        return {'document_id': str(document_id), 'version_id': str(version.id), 'indexed_elements': count,
                'embedding_version': settings.embedding_version}


@router.delete('/documents/{document_id}', status_code=204)
async def delete_document_vectors(document_id: UUID, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    await vector_index.delete_document(x_tenant_id, document_id)
