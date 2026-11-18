from __future__ import annotations

import asyncio
from uuid import UUID

from redis.asyncio import Redis

from app.core.config import Settings
from app.ingestion.service import IngestionService


class RedisIngestionQueue:
    def __init__(self, service: IngestionService, settings: Settings) -> None:
        self.service = service
        self.settings = settings
        self.redis = Redis.from_url(settings.redis_url, decode_responses=True)

    async def enqueue(self, job_id: UUID) -> None:
        await self.redis.rpush(self.settings.ingestion_queue_name, str(job_id))

    async def run_forever(self) -> None:
        try:
            while True:
                item = await self.redis.blpop(self.settings.ingestion_queue_name, timeout=5)
                if not item:
                    continue
                await self._process_with_retries(UUID(item[1]))
        finally:
            await self.redis.aclose()

    async def _process_with_retries(self, job_id: UUID) -> None:
        for _ in range(self.service.settings.ingestion_max_retries + 1):
            await self.service.process_job(job_id)
            async with self.service.session_factory() as session:
                from app.models import DocumentProcessingJob
                job = await session.get(DocumentProcessingJob, job_id)
                if not job or job.status != 'queued':
                    return
                attempt = job.attempt_count
            await asyncio.sleep(self.service.settings.ingestion_retry_backoff_seconds * max(1, attempt))
