from types import SimpleNamespace

import pytest

from app.rag.evidence import INSUFFICIENT_ANSWER, EvidencePolicy, citation_accuracy, verify_citations
from app.rag.evaluation import DEFAULT_EVALUATION_DATASET, evaluate_retrieval
from app.rag.generation import GenerationResult
from app.rag.models import RAGDocument, RetrievedEvidence
from app.rag.preprocess import preprocess_query
from app.rag.retrieval import BM25Retriever
from app.rag.rerank import Reranker
from app.rag.service import RAGService


def document(element_id: str, content: str) -> RAGDocument:
    return RAGDocument(element_id, 'doc-1', 'Annual report', content, page_number=4)


def test_query_preprocessing_supports_arabic_and_classification():
    arabic = preprocess_query('  ما هو صافي الربح؟  ')
    english = preprocess_query('Compare annual revenue')
    assert arabic.language == 'ar'
    assert arabic.classification == 'factual'
    assert english.language == 'en'
    assert english.classification == 'comparative'


def test_bm25_and_metrics():
    docs = [document('a', 'Revenue was 100 million.'), document('b', 'Operating expenses were 20 million.')]
    results = BM25Retriever(docs).search('revenue', 2)
    assert results[0][0].element_id == 'a'
    metrics = evaluate_retrieval(DEFAULT_EVALUATION_DATASET, [['fixture-en-1'], ['fixture-ar-1']])
    assert metrics['recall_at_k'] == 1.0
    assert metrics['mrr'] == 1.0


def test_citation_verifier_rejects_fabricated_ids():
    evidence = [RetrievedEvidence('E-a', document('a', 'Revenue was 100 million.'), 0.9)]
    citations = verify_citations(['E-a', 'E-fabricated'], evidence)
    assert len(citations) == 1
    assert citation_accuracy('Answer [E-a] [E-fabricated]', citations, evidence) == 0.5


@pytest.mark.asyncio
async def test_rag_returns_insufficient_when_no_authorized_evidence():
    class EmptyVector:
        async def search(self, *args, **kwargs):
            return []
    service = RAGService(EmptyVector(), None, Reranker('not-loaded'), EvidencePolicy(), 5, 5, 3)
    result = await service.answer('tenant-a', 'What is revenue?', [document('a', 'Unrelated text')])
    assert result.answer == INSUFFICIENT_ANSWER
    assert result.citations == []
    assert result.sufficient_evidence is False


@pytest.mark.asyncio
async def test_rag_uses_only_verified_citations():
    class FakeVector:
        async def search(self, *args, **kwargs):
            return [SimpleNamespace(score=0.9, payload={'element_id': 'a', 'document_id': 'doc-1', 'document_name': 'Annual report', 'page_number': 4})]
    class FakeGenerator:
        async def generate(self, *args, **kwargs):
            return GenerationResult('Revenue was 100 million. [E-a]', ['E-a'])
    service = RAGService(FakeVector(), FakeGenerator(), Reranker('not-loaded'), EvidencePolicy(minimum_score=0.01), 5, 5, 3)
    result = await service.answer('tenant-a', 'What is revenue?', [document('a', 'Revenue was 100 million.')])
    assert result.sufficient_evidence is True
    assert result.citations[0].document_id == 'doc-1'
    assert result.citations[0].page_number == 4
