from __future__ import annotations

import uuid
from dataclasses import dataclass
from typing import Any, Sequence

from qdrant_client import AsyncQdrantClient, models

from app.embeddings.service import HuggingFaceEmbedder


@dataclass(frozen=True)
class SearchHit:
    point_id: str
    score: float
    payload: dict[str, Any]


class VectorIndex:
    """Qdrant adapter with mandatory tenant scoping on every operation."""

    def __init__(self, client: AsyncQdrantClient, collection: str, embedder: HuggingFaceEmbedder):
        self.client = client
        self.collection = collection
        self.embedder = embedder

    @staticmethod
    def _value(element: Any, name: str, default: Any = None) -> Any:
        if isinstance(element, dict):
            return element.get(name, default)
        return getattr(element, name, default)

    @staticmethod
    def _point_id(tenant_id: uuid.UUID | str, element_id: uuid.UUID | str, version: str) -> str:
        return str(uuid.uuid5(uuid.NAMESPACE_URL, f'{tenant_id}:{element_id}:{version}'))

    @staticmethod
    def _match(key: str, value: uuid.UUID | str) -> models.FieldCondition:
        return models.FieldCondition(key=key, match=models.MatchValue(value=str(value)))

    def _tenant_filter(self, tenant_id: uuid.UUID | str, department_id: uuid.UUID | str | None = None,
                       **extra: str | None) -> models.Filter:
        must = [self._match('tenant_id', tenant_id)]
        if department_id is not None:
            must.append(self._match('department_id', department_id))
        must.extend(self._match(key, value) for key, value in extra.items() if value is not None)
        return models.Filter(must=must)

    async def ensure_collection(self) -> int:
        dimension = self.embedder.dimension
        exists = await self.client.collection_exists(self.collection)
        if not exists:
            await self.client.create_collection(
                collection_name=self.collection,
                vectors_config=models.VectorParams(size=dimension, distance=models.Distance.COSINE),
            )
        else:
            info = await self.client.get_collection(self.collection)
            configured = getattr(getattr(info, 'config', None), 'params', None)
            configured_vectors = getattr(configured, 'vectors', None)
            configured_size = getattr(configured_vectors, 'size', None)
            if configured_size is not None and configured_size != dimension:
                raise ValueError(f'Qdrant dimension mismatch: collection={configured_size}, model={dimension}')
        for field in ('tenant_id', 'department_id', 'document_id', 'document_version_id', 'embedding_version', 'language'):
            try:
                await self.client.create_payload_index(
                    collection_name=self.collection, field_name=field,
                    field_schema=models.PayloadSchemaType.KEYWORD,
                )
            except Exception:
                pass
        return dimension

    async def index_elements(self, tenant_id: uuid.UUID | str, document_id: uuid.UUID | str,
                             document_version_id: uuid.UUID | str, elements: Sequence[Any],
                             department_id: uuid.UUID | str | None = None,
                             document_name: str | None = None,
                             language: str | None = None) -> int:
        if not tenant_id:
            raise ValueError('tenant_id is required')
        if not elements:
            return 0
        await self.ensure_collection()
        texts = [str(self._value(element, 'content', '')) for element in elements]
        vectors = self.embedder.embed(texts)
        if vectors.shape[0] != len(elements) or vectors.shape[1] != self.embedder.dimension:
            raise ValueError('embedder returned an unexpected shape')
        points = []
        for element, vector in zip(elements, vectors):
            element_id = self._value(element, 'id')
            if element_id is None:
                raise ValueError('every element must have an id')
            payload = {
                'tenant_id': str(tenant_id), 'department_id': str(department_id) if department_id else None,
                'document_id': str(document_id), 'document_version_id': str(document_version_id),
                'element_id': str(element_id), 'element_type': self._value(element, 'element_type'),
                'page_number': self._value(element, 'page_number'), 'sheet_name': self._value(element, 'sheet_name'),
                'language': self._value(element, 'language', language), 'document_name': document_name,
                'source_passage': self._value(element, 'content', ''),
                'embedding_model': self.embedder.settings.model_name,
                'embedding_revision': self.embedder.settings.revision, 'embedding_version': self.embedder.settings.version,
            }
            points.append(models.PointStruct(
                id=self._point_id(tenant_id, element_id, self.embedder.settings.version),
                vector=vector.tolist(), payload=payload,
            ))
        await self.client.upsert(collection_name=self.collection, points=points, wait=True)
        return len(points)

    async def search(self, tenant_id: uuid.UUID | str, query: str, limit: int = 10,
                     department_id: uuid.UUID | str | None = None,
                     embedding_version: str | None = None) -> list[SearchHit]:
        if not tenant_id:
            raise ValueError('tenant_id is required')
        if not query.strip() or limit < 1:
            return []
        await self.ensure_collection()
        vector = self.embedder.embed([query])[0].tolist()
        query_filter = self._tenant_filter(tenant_id, department_id, embedding_version=embedding_version)
        result = await self.client.query_points(
            collection_name=self.collection, query=vector, query_filter=query_filter,
            limit=limit, with_payload=True,
        )
        points = getattr(result, 'points', result)
        return [SearchHit(str(point.id), float(point.score), dict(point.payload or {})) for point in points]

    async def delete_document(self, tenant_id: uuid.UUID | str, document_id: uuid.UUID | str) -> None:
        if not tenant_id:
            raise ValueError('tenant_id is required')
        await self.client.delete(
            collection_name=self.collection,
            points_selector=models.FilterSelector(filter=self._tenant_filter(tenant_id, document_id=document_id)),
            wait=True,
        )

    async def reindex_document(self, tenant_id: uuid.UUID | str, document_id: uuid.UUID | str,
                               document_version_id: uuid.UUID | str, elements: Sequence[Any],
                               department_id: uuid.UUID | str | None = None,
                               document_name: str | None = None,
                               language: str | None = None) -> int:
        if not tenant_id:
            raise ValueError('tenant_id is required')
        await self.client.delete(
            collection_name=self.collection,
            points_selector=models.FilterSelector(filter=self._tenant_filter(tenant_id, document_id=document_id)),
            wait=True,
        )
        return await self.index_elements(tenant_id, document_id, document_version_id, elements, department_id, document_name, language)
