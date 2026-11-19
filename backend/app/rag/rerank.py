from __future__ import annotations

from typing import Sequence

from .models import RetrievedEvidence
from .preprocess import tokenize


class Reranker:
    def __init__(self, model_name: str, device: str = 'auto'):
        self.model_name, self.requested_device = model_name, device
        self._tokenizer = None
        self._model = None
        self._device = None

    def _load(self) -> None:
        if self._model is not None:
            return
        import torch
        from transformers import AutoModelForSequenceClassification, AutoTokenizer
        if self.requested_device == 'cuda' and not torch.cuda.is_available():
            raise RuntimeError('CUDA requested for reranker but unavailable')
        self._device = 'cuda' if self.requested_device == 'cuda' or (self.requested_device == 'auto' and torch.cuda.is_available()) else 'cpu'
        self._tokenizer = AutoTokenizer.from_pretrained(self.model_name)
        self._model = AutoModelForSequenceClassification.from_pretrained(self.model_name).to(self._device).eval()

    @staticmethod
    def _lexical(query: str, passage: str) -> float:
        q, p = set(tokenize(query)), set(tokenize(passage))
        return len(q & p) / max(len(q), 1)

    def rerank(self, query: str, evidence: Sequence[RetrievedEvidence], use_model: bool = False) -> list[RetrievedEvidence]:
        if not evidence:
            return []
        if not use_model:
            for item in evidence:
                item.rerank_score = self._lexical(query, item.document.content)
                item.score = item.rerank_score
            return sorted(evidence, key=lambda item: item.score, reverse=True)
        self._load()
        import torch
        pairs = [(query, item.document.content) for item in evidence]
        tokens = self._tokenizer(pairs, padding=True, truncation=True, max_length=512, return_tensors='pt').to(self._device)
        with torch.inference_mode():
            logits = self._model(**tokens).logits
        scores = logits[:, -1].detach().cpu().tolist() if logits.shape[-1] > 1 else logits[:, 0].detach().cpu().tolist()
        for item, score in zip(evidence, scores):
            item.rerank_score = float(score)
            item.score = float(score)
        return sorted(evidence, key=lambda item: item.score, reverse=True)
