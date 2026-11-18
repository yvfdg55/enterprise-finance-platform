from __future__ import annotations

import asyncio
from uuid import UUID

from app.ingestion.service import IngestionService


class IngestionQueue:
    """Process-isolated deployments can replace this queue with Redis/Celery.

    The interface deliberately keeps enqueue separate from processing so that the
    API never performs parsing on the request thread.
    """

    def __init__(self, service: IngestionService) -> None:
        self.service = service
        self._tasks: set[asyncio.Task[None]] = set()

    def enqueue(self, job_id: UUID) -> None:
        task = asyncio.create_task(self._run(job_id))
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def _run(self, job_id: UUID) -> None:
        for _ in range(self.service.settings.ingestion_max_retries + 1):
            await self.service.process_job(job_id)
            async with self.service.session_factory() as session:
                from app.models import DocumentProcessingJob
                job = await session.get(DocumentProcessingJob, job_id)
                if not job or job.status != 'queued':
                    return
                attempt = job.attempt_count
            await asyncio.sleep(self.service.settings.ingestion_retry_backoff_seconds * max(1, attempt))
