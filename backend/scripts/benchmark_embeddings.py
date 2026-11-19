"""Run: python -m scripts.benchmark_embeddings --texts ..."""
from __future__ import annotations

import argparse
import json

from app.core.config import get_settings
from app.embeddings import EmbeddingSettings, HuggingFaceEmbedder


def main() -> None:
    parser = argparse.ArgumentParser(description='Benchmark Hugging Face embeddings')
    parser.add_argument('--texts', nargs='+', default=['Enterprise financial report', 'تقرير مالي للمؤسسة'])
    parser.add_argument('--iterations', type=int, default=1)
    args = parser.parse_args()
    config = get_settings()
    embedder = HuggingFaceEmbedder(EmbeddingSettings(
        model_name=config.embedding_model_name, revision=config.embedding_model_revision,
        device=config.embedding_device, batch_size=config.embedding_batch_size,
        max_length=config.embedding_max_length, normalize=config.normalize_embeddings,
        version=config.embedding_version,
    ))
    print(json.dumps(embedder.benchmark(args.texts, args.iterations), ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
