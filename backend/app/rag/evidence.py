from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Iterable, Sequence

from .models import Citation, RetrievedEvidence


INSUFFICIENT_ANSWER = 'لا يمكن للنظام إثبات الإجابة من الأدلة المصرح بها والمتاحة.'


@dataclass(frozen=True)
class EvidencePolicy:
    minimum_items: int = 1
    minimum_score: float = 0.15
    max_context_chars: int = 18000

    def sufficient(self, evidence: Sequence[RetrievedEvidence]) -> bool:
        return len(evidence) >= self.minimum_items and any(item.score >= self.minimum_score for item in evidence)


def compress_context(evidence: Sequence[RetrievedEvidence], max_chars: int) -> list[RetrievedEvidence]:
    selected: list[RetrievedEvidence] = []
    used = 0
    for item in evidence:
        remaining = max_chars - used
        if remaining <= 0:
            break
        content = item.document.content.strip()
        if len(content) > remaining:
            content = content[:remaining].rsplit(' ', 1)[0] + '…'
        if not content:
            continue
        item.document = type(item.document)(**{**item.document.__dict__, 'content': content})
        selected.append(item)
        used += len(content)
    return selected


def construct_context(evidence: Sequence[RetrievedEvidence], max_chars: int) -> str:
    compressed = compress_context(evidence, max_chars)
    return '\n\n'.join(
        f'[{item.evidence_id}] Document ID: {item.document.document_id}\n'
        f'Document: {item.document.document_name}\n'
        f'Page: {item.document.page_number if item.document.page_number is not None else "N/A"}\n'
        f'Passage: {item.document.content}'
        for item in compressed
    )


def verify_citations(citation_ids: Iterable[str], evidence: Sequence[RetrievedEvidence]) -> list[Citation]:
    allowed = {item.evidence_id: item for item in evidence}
    seen: set[str] = set()
    citations: list[Citation] = []
    for citation_id in citation_ids:
        if citation_id in seen or citation_id not in allowed:
            continue
        seen.add(citation_id)
        doc = allowed[citation_id].document
        citations.append(Citation(
            evidence_id=citation_id, document_id=doc.document_id,
            document_name=doc.document_name, page_number=doc.page_number,
            source_passage=doc.content,
        ))
    return citations


def citation_accuracy(answer: str, citations: Sequence[Citation], evidence: Sequence[RetrievedEvidence]) -> float:
    valid_ids = {item.evidence_id for item in evidence}
    mentioned = set(re.findall(r'\[([A-Za-z0-9_-]+)\]', answer))
    if not mentioned:
        return 0.0
    valid = mentioned & valid_ids
    return len(valid) / len(mentioned)


def faithfulness_score(answer: str, citations: Sequence[Citation]) -> float:
    if not answer.strip() or not citations:
        return 0.0
    answer_terms = set(re.findall(r'[\w\u0600-\u06ff]+', answer.lower()))
    source_terms = set(re.findall(r'[\w\u0600-\u06ff]+', ' '.join(c.source_passage for c in citations).lower()))
    return len(answer_terms & source_terms) / max(len(answer_terms), 1)
