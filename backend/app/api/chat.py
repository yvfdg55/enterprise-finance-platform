from __future__ import annotations

from uuid import UUID

from fastapi import APIRouter, Header, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy import select

from app.core.config import get_settings
from app.database.session import AsyncSessionLocal
from app.models import Document, DocumentElement, DocumentVersion
from app.rag import ChatMessage, EvidencePolicy, GroundedGenerator, RAGDocument, RAGService, Reranker
from app.vector import VectorIndex
from app.api.semantic import vector_index

settings = get_settings()
generator = GroundedGenerator(settings.rag_llm_api_base, settings.rag_llm_api_key, settings.rag_generation_model)
rag_service = RAGService(
    vector_index=vector_index, generator=generator,
    reranker=Reranker(settings.rag_reranker_model_name, settings.rag_reranker_device),
    policy=EvidencePolicy(settings.rag_min_evidence, settings.rag_minimum_score, settings.rag_context_max_chars),
    dense_limit=settings.rag_top_k_dense, bm25_limit=settings.rag_top_k_bm25, final_limit=settings.rag_top_k_final,
)
router = APIRouter(prefix='/api/v1', tags=['rag-chat'])


class ConversationMessage(BaseModel):
    role: str = Field(pattern='^(user|assistant)$')
    content: str = Field(min_length=1, max_length=12000)


class ChatRequest(BaseModel):
    query: str = Field(min_length=1, max_length=4000)
    conversation_id: str | None = Field(default=None, max_length=200)
    messages: list[ConversationMessage] = Field(default_factory=list, max_length=50)
    department_id: UUID | None = None


def _to_document(element: DocumentElement, document: Document) -> RAGDocument:
    return RAGDocument(
        element_id=str(element.id), document_id=str(document.id), document_name=document.title,
        content=element.content, page_number=element.page_number, sheet_name=element.sheet_name,
        language=document.detected_language, tenant_id=str(element.tenant_id),
    )


@router.post('/chat')
async def chat(request: ChatRequest, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    async with AsyncSessionLocal() as session:
        rows = (await session.execute(
            select(DocumentElement, Document).join(DocumentVersion, DocumentVersion.id == DocumentElement.document_version_id)
            .join(Document, Document.id == DocumentVersion.document_id)
            .where(DocumentElement.tenant_id == x_tenant_id, Document.tenant_id == x_tenant_id)
        )).all()
    documents = [_to_document(element, document) for element, document in rows]
    history = [ChatMessage(role=item.role, content=item.content) for item in request.messages[-settings.rag_conversation_max_messages:]]
    try:
        result = await rag_service.answer(
            tenant_id=str(x_tenant_id), query=request.query, documents=documents,
            history=history, department_id=str(request.department_id) if request.department_id else None,
        )
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    return {
        'answer': result.answer,
        'citations': [
            {'evidence_id': citation.evidence_id, 'document_id': citation.document_id,
             'document_name': citation.document_name, 'page_number': citation.page_number,
             'source_passage': citation.source_passage}
            for citation in result.citations
        ],
        'evidence': [
            {'evidence_id': item.evidence_id, 'document_id': item.document.document_id,
             'document_name': item.document.document_name, 'page_number': item.document.page_number,
             'sheet_name': item.document.sheet_name, 'score': item.score,
             'dense_score': item.dense_score, 'bm25_score': item.bm25_score,
             'rerank_score': item.rerank_score, 'source_passage': item.document.content,
             'rank_sources': item.rank_sources}
            for item in result.evidence
        ],
        'conversation_id': request.conversation_id,
        'query': {'original': result.query.original, 'normalized': result.query.normalized,
                  'language': result.query.language, 'classification': result.query.classification},
        'metadata': {**result.metadata, 'sufficient_evidence': result.sufficient_evidence,
                     'faithfulness': result.faithfulness_score, 'answer_correctness': result.answer_correctness_score},
    }
