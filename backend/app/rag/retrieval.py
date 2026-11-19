from __future__ import annotations

import math
from collections import Counter, defaultdict
from typing import Iterable, Sequence

from .models import RAGDocument, RetrievedEvidence
from .preprocess import tokenize


class BM25Retriever:
    def __init__(self, documents: Sequence[RAGDocument], k1: float = 1.5, b: float = 0.75):
        self.documents = list(documents)
        self.k1, self.b = k1, b
        self.tokens = [tokenize(doc.content) for doc in self.documents]
        self.avgdl = sum(map(len, self.tokens)) / max(len(self.tokens), 1)
        self.df: Counter[str] = Counter()
        for tokens in self.tokens:
            self.df.update(set(tokens))

    def search(self, query: str, limit: int) -> list[tuple[RAGDocument, float]]:
        query_tokens = tokenize(query)
        if not query_tokens or not self.documents:
            return []
        total = len(self.documents)
        scored: list[tuple[RAGDocument, float]] = []
        for doc, tokens in zip(self.documents, self.tokens):
            counts = Counter(tokens)
            score = 0.0
            for term in query_tokens:
                if not counts[term]:
                    continue
                idf = math.log(1 + (total - self.df[term] + 0.5) / (self.df[term] + 0.5))
                score += idf * (counts[term] * (self.k1 + 1)) / (
                    counts[term] + self.k1 * (1 - self.b + self.b * len(tokens) / max(self.avgdl, 1))
                )
            if score > 0:
                scored.append((doc, score))
        return sorted(scored, key=lambda item: item[1], reverse=True)[:limit]


def reciprocal_rank_fusion(ranked_lists: Sequence[Sequence[tuple[str, float]]], k: int = 60) -> dict[str, float]:
    fused: defaultdict[str, float] = defaultdict(float)
    for ranked in ranked_lists:
        for rank, (key, _score) in enumerate(ranked, start=1):
            fused[key] += 1.0 / (k + rank)
    return dict(fused)


def fuse_evidence(dense: Sequence[RetrievedEvidence], lexical: Sequence[tuple[RAGDocument, float]], limit: int) -> list[RetrievedEvidence]:
    by_id = {item.evidence_id: item for item in dense}
    bm25_ranked: list[tuple[str, float]] = []
    for doc, score in lexical:
        evidence_id = f'E-{doc.element_id}'
        item = by_id.get(evidence_id)
        if item is None:
            item = RetrievedEvidence(evidence_id=evidence_id, document=doc, score=score, bm25_score=score)
            by_id[evidence_id] = item
        else:
            item.bm25_score = score
        item.rank_sources.append('bm25')
        bm25_ranked.append((evidence_id, score))
    dense_ranked = [(item.evidence_id, item.dense_score if item.dense_score is not None else item.score) for item in dense]
    fused_scores = reciprocal_rank_fusion([dense_ranked, bm25_ranked])
    for key, score in fused_scores.items():
        by_id[key].score = score
    return sorted(by_id.values(), key=lambda item: item.score, reverse=True)[:limit]
