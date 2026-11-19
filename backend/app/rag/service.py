from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence

from app.vector import VectorIndex

from .evidence import INSUFFICIENT_ANSWER, EvidencePolicy, citation_accuracy, construct_context, faithfulness_score, verify_citations
from .generation import GenerationResult, GroundedGenerator
from .models import ChatMessage, RAGDocument, RAGResponse, RetrievedEvidence
from .preprocess import preprocess_query
from .retrieval import BM25Retriever, fuse_evidence
from .rerank import Reranker


class RAGService:
    def __init__(self, vector_index: VectorIndex, generator: GroundedGenerator, reranker: Reranker, policy: EvidencePolicy,
                 dense_limit: int = 20, bm25_limit: int = 20, final_limit: int = 8):
        self.vector_index, self.generator, self.reranker, self.policy = vector_index, generator, reranker, policy
        self.dense_limit, self.bm25_limit, self.final_limit = dense_limit, bm25_limit, final_limit

    async def retrieve(self, tenant_id: str, query: str, documents: Sequence[RAGDocument], department_id: str | None = None) -> tuple[object, list[RetrievedEvidence]]:
        query_info = preprocess_query(query)
        dense_hits = await self.vector_index.search(tenant_id, query_info.normalized, self.dense_limit, department_id)
        dense: list[RetrievedEvidence] = []
        by_element = {doc.element_id: doc for doc in documents}
        for hit in dense_hits:
            payload = hit.payload
            element_id = str(payload.get('element_id', ''))
            doc = by_element.get(element_id) or RAGDocument(
                element_id=element_id, document_id=str(payload.get('document_id', '')),
                document_name=str(payload.get('document_name') or payload.get('document_id', '')),
                content=str(payload.get('source_passage', '')), page_number=payload.get('page_number'),
                sheet_name=payload.get('sheet_name'), language=payload.get('language'), tenant_id=str(tenant_id),
            )
            dense.append(RetrievedEvidence(
                evidence_id=f'E-{element_id}', document=doc, score=float(hit.score), dense_score=float(hit.score), rank_sources=['dense'],
            ))
        lexical = BM25Retriever(documents).search(query_info.normalized, self.bm25_limit)
        fused = fuse_evidence(dense, lexical, self.final_limit * 3)
        return query_info, self.reranker.rerank(query_info.normalized, fused)[:self.final_limit]

    async def answer(self, tenant_id: str, query: str, documents: Sequence[RAGDocument], history: Sequence[ChatMessage] = (),
                     department_id: str | None = None) -> RAGResponse:
        query_info, evidence = await self.retrieve(tenant_id, query, documents, department_id)
        if not self.policy.sufficient(evidence):
            return RAGResponse(INSUFFICIENT_ANSWER, [], evidence, query_info, False, faithfulness_score=0.0, answer_correctness_score=0.0,
                               metadata={'reason': 'insufficient_evidence'})
        context = construct_context(evidence, self.policy.max_context_chars)
        generated = await self.generator.generate(query_info, context, history)
        citations = verify_citations(generated.citation_ids, evidence)
        sufficient = not generated.insufficient and bool(generated.answer) and bool(citations)
        answer = generated.answer if sufficient else INSUFFICIENT_ANSWER
        accuracy = citation_accuracy(generated.answer, citations, evidence)
        faithfulness = faithfulness_score(answer, citations)
        return RAGResponse(answer, citations if sufficient else [], evidence, query_info, sufficient,
                           faithfulness_score=faithfulness, answer_correctness_score=accuracy,
                           metadata={'citation_accuracy': accuracy, 'dense_candidates': len(evidence)})
