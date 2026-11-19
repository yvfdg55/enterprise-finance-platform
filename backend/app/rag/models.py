from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Literal


@dataclass(frozen=True)
class ChatMessage:
    role: Literal['user', 'assistant', 'system']
    content: str


@dataclass(frozen=True)
class RAGDocument:
    element_id: str
    document_id: str
    document_name: str
    content: str
    page_number: int | None = None
    sheet_name: str | None = None
    language: str | None = None
    tenant_id: str | None = None
    department_id: str | None = None


@dataclass
class RetrievedEvidence:
    evidence_id: str
    document: RAGDocument
    score: float
    dense_score: float | None = None
    bm25_score: float | None = None
    rerank_score: float | None = None
    rank_sources: list[str] = field(default_factory=list)


@dataclass(frozen=True)
class Citation:
    evidence_id: str
    document_id: str
    document_name: str
    page_number: int | None
    source_passage: str


@dataclass(frozen=True)
class QueryInfo:
    original: str
    normalized: str
    language: str
    classification: str


@dataclass
class RAGResponse:
    answer: str
    citations: list[Citation]
    evidence: list[RetrievedEvidence]
    query: QueryInfo
    sufficient_evidence: bool
    faithfulness_score: float | None = None
    answer_correctness_score: float | None = None
    metadata: dict[str, Any] = field(default_factory=dict)
