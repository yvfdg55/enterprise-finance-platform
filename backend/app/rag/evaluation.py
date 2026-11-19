from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Sequence

from .models import RAGDocument
from .preprocess import tokenize


@dataclass(frozen=True)
class EvaluationExample:
    query: str
    relevant_element_ids: frozenset[str]
    expected_answer_terms: frozenset[str]


@dataclass(frozen=True)
class EvaluationMetrics:
    recall_at_k: float
    mrr: float
    ndcg: float
    citation_accuracy: float
    faithfulness: float
    answer_correctness: float


def recall_at_k(predicted: Sequence[str], relevant: set[str], k: int) -> float:
    return len(set(predicted[:k]) & relevant) / max(len(relevant), 1)


def reciprocal_rank(predicted: Sequence[str], relevant: set[str]) -> float:
    for index, item in enumerate(predicted, 1):
        if item in relevant:
            return 1.0 / index
    return 0.0


def ndcg(predicted: Sequence[str], relevant: set[str], k: int) -> float:
    dcg = sum((1.0 / math.log2(index + 2)) for index, item in enumerate(predicted[:k]) if item in relevant)
    ideal = sum(1.0 / math.log2(index + 2) for index in range(min(k, len(relevant))))
    return dcg / ideal if ideal else 0.0


def evaluate_retrieval(examples: Sequence[EvaluationExample], predictions: Sequence[Sequence[str]], k: int = 5) -> dict[str, float]:
    if len(examples) != len(predictions):
        raise ValueError('examples and predictions must have equal length')
    if not examples:
        return {'recall_at_k': 0.0, 'mrr': 0.0, 'ndcg': 0.0}
    return {
        'recall_at_k': sum(recall_at_k(p, set(e.relevant_element_ids), k) for e, p in zip(examples, predictions)) / len(examples),
        'mrr': sum(reciprocal_rank(p, set(e.relevant_element_ids)) for e, p in zip(examples, predictions)) / len(examples),
        'ndcg': sum(ndcg(p, set(e.relevant_element_ids), k) for e, p in zip(examples, predictions)) / len(examples),
    }


DEFAULT_EVALUATION_DATASET = [
    EvaluationExample('What is the revenue?', frozenset({'fixture-en-1'}), frozenset({'revenue'})),
    EvaluationExample('ما هو صافي الربح؟', frozenset({'fixture-ar-1'}), frozenset({'صافي', 'الربح'})),
]
