import asyncio

from app.core.config import get_settings
from app.database.session import AsyncSessionLocal
from app.ingestion.queue.redis_queue import RedisIngestionQueue
from app.ingestion.service import IngestionService


async def main() -> None:
    settings = get_settings()
    service = IngestionService(AsyncSessionLocal, settings=settings)
    await RedisIngestionQueue(service, settings).run_forever()


if __name__ == '__main__':
    asyncio.run(main())
