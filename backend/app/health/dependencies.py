import asyncio

from qdrant_client import AsyncQdrantClient
from redis.asyncio import Redis

from app.core.config import get_settings

settings = get_settings()


def qdrant_client() -> AsyncQdrantClient:
    return AsyncQdrantClient(url=settings.qdrant_url, api_key=settings.qdrant_api_key)


def redis_client() -> Redis:
    return Redis.from_url(settings.redis_url, socket_connect_timeout=settings.redis_timeout_seconds)


async def check_qdrant() -> bool:
    client = qdrant_client()
    try:
        await asyncio.wait_for(client.get_collections(), timeout=settings.health_check_timeout_seconds)
        return True
    finally:
        await client.close()


async def check_redis() -> bool:
    client = redis_client()
    try:
        return bool(await asyncio.wait_for(client.ping(), timeout=settings.redis_timeout_seconds))
    finally:
        await client.aclose()
