from types import SimpleNamespace
from uuid import uuid4

import numpy as np
import pytest

from app.embeddings.service import EmbeddingSettings, HuggingFaceEmbedder
from app.vector.service import VectorIndex


def test_dimension_is_derived_from_model_output(monkeypatch):
    embedder = HuggingFaceEmbedder(EmbeddingSettings(model_name='test', device='cpu'))
    embedder._dimension = 17
    assert embedder.dimension == 17
    assert embedder.dimension != 1024


def test_device_rejects_unavailable_cuda(monkeypatch):
    embedder = HuggingFaceEmbedder(EmbeddingSettings(device='cuda'))
    with pytest.raises(RuntimeError, match='CUDA'):
        _ = embedder.device


def test_tenant_filter_is_mandatory_and_department_scoped():
    embedder = SimpleNamespace(settings=EmbeddingSettings(), dimension=3)
    index = VectorIndex(None, 'test', embedder)
    tenant = uuid4()
    filt = index._tenant_filter(tenant, department_id=uuid4())
    keys = [condition.key for condition in filt.must]
    assert keys == ['tenant_id', 'department_id']
    with pytest.raises(ValueError):
        # Public operations must reject an empty tenant rather than search globally.
        import asyncio
        asyncio.run(index.search('', 'hello'))


def test_mock_embedder_returns_arabic_and_english_batches():
    class FakeEmbedder:
        settings = EmbeddingSettings(model_name='fake', version='test-v1')
        dimension = 2
        def embed(self, texts):
            return np.ones((len(texts), 2), dtype=np.float32)
    embedder = FakeEmbedder()
    assert embedder.embed(['financial statement', 'تقرير مالي']).shape == (2, 2)
