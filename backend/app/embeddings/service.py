"""Hugging Face embedding generation with lazy model loading.

The import of torch/transformers is intentionally deferred until the first
inference so API startup and unit tests do not download model weights.
"""
from __future__ import annotations

from dataclasses import dataclass
from time import perf_counter
from typing import Any, Sequence

import numpy as np


@dataclass(frozen=True)
class EmbeddingSettings:
    model_name: str = 'BAAI/bge-m3'
    revision: str | None = None
    device: str = 'auto'
    batch_size: int = 8
    max_length: int = 8192
    normalize: bool = True
    version: str = 'bge-m3-dense-v1'


class HuggingFaceEmbedder:
    """Dense mean-pooled embeddings for any encoder-style HF model."""

    def __init__(self, settings: EmbeddingSettings):
        self.settings = settings
        self._tokenizer: Any = None
        self._model: Any = None
        self._device: str | None = None
        self._dimension: int | None = None

    @property
    def device(self) -> str:
        if self._device is None:
            if self.settings.device not in {'auto', 'cpu', 'cuda'}:
                raise ValueError('device must be auto, cpu, or cuda')
            if self.settings.device == 'cuda':
                try:
                    import torch
                except ImportError as exc:
                    raise RuntimeError('CUDA was requested but PyTorch is not installed') from exc
                if not torch.cuda.is_available():
                    raise RuntimeError('CUDA was requested but is not available')
                self._device = 'cuda'
            elif self.settings.device == 'auto':
                try:
                    import torch
                    self._device = 'cuda' if torch.cuda.is_available() else 'cpu'
                except ImportError:
                    self._device = 'cpu'
            else:
                self._device = 'cpu'
        return self._device

    def _load(self) -> None:
        if self._model is not None:
            return
        from transformers import AutoModel, AutoTokenizer
        kwargs = {'revision': self.settings.revision} if self.settings.revision else {}
        self._tokenizer = AutoTokenizer.from_pretrained(self.settings.model_name, **kwargs)
        self._model = AutoModel.from_pretrained(self.settings.model_name, **kwargs)
        self._model.to(self.device)
        self._model.eval()

    @staticmethod
    def _mean_pool(last_hidden_state: Any, attention_mask: Any) -> Any:
        mask = attention_mask.unsqueeze(-1).expand(last_hidden_state.size()).float()
        return (last_hidden_state * mask).sum(1) / mask.sum(1).clamp(min=1e-9)

    def embed(self, texts: Sequence[str]) -> np.ndarray:
        if not texts:
            return np.empty((0, self.dimension), dtype=np.float32)
        self._load()
        import torch
        outputs: list[np.ndarray] = []
        with torch.inference_mode():
            for start in range(0, len(texts), self.settings.batch_size):
                batch = list(texts[start:start + self.settings.batch_size])
                tokens = self._tokenizer(
                    batch, padding=True, truncation=True,
                    max_length=self.settings.max_length, return_tensors='pt',
                )
                tokens = {key: value.to(self.device) for key, value in tokens.items()}
                model_output = self._model(**tokens)
                pooled = self._mean_pool(model_output.last_hidden_state, tokens['attention_mask'])
                if self.settings.normalize:
                    pooled = torch.nn.functional.normalize(pooled, p=2, dim=1)
                outputs.append(pooled.detach().cpu().numpy().astype(np.float32))
        result = np.concatenate(outputs, axis=0)
        self._dimension = int(result.shape[1])
        return result

    @property
    def dimension(self) -> int:
        if self._dimension is None:
            self.embed(['dimension probe'])
        assert self._dimension is not None
        return self._dimension

    def benchmark(self, texts: Sequence[str], iterations: int = 1) -> dict[str, float | int | None]:
        if not texts or iterations < 1:
            raise ValueError('texts must be non-empty and iterations must be positive')
        started = perf_counter()
        count = 0
        for _ in range(iterations):
            count += len(self.embed(texts))
        elapsed = perf_counter() - started
        memory_mb = None
        try:
            import torch
            if self.device == 'cuda':
                memory_mb = float(torch.cuda.max_memory_allocated() / 1024**2)
        except (ImportError, RuntimeError):
            pass
        return {
            'documents': count,
            'seconds': elapsed,
            'items_per_second': count / elapsed if elapsed else 0.0,
            'milliseconds_per_item': elapsed * 1000 / count if count else 0.0,
            'dimension': self.dimension,
            'device': self.device,
            'peak_gpu_memory_mb': memory_mb,
        }
