import asyncio
from typing import Any

from fastapi import APIRouter, Header, status
from fastapi.responses import JSONResponse

from app.core.config import get_settings
from app.core.exceptions import ServiceNotReadyError
from app.core.i18n import message, resolve_language
from app.db.session import check_database
from app.health.dependencies import check_qdrant, check_redis

router = APIRouter(tags=['health'])
settings = get_settings()


@router.get('/health/live')
async def live(accept_language: str | None = Header(default=None)) -> dict[str, str]:
    language = resolve_language(accept_language, settings.default_language)
    return {'status': 'live', 'message': message('live', language), 'version': settings.app_version}


@router.get('/health')
async def health(accept_language: str | None = Header(default=None)) -> dict[str, str]:
    language = resolve_language(accept_language, settings.default_language)
    return {'status': 'healthy', 'message': message('healthy', language), 'version': settings.app_version}


@router.get('/health/ready')
async def ready(accept_language: str | None = Header(default=None)) -> dict[str, Any]:
    language = resolve_language(accept_language, settings.default_language)
    checks = await asyncio.gather(
        check_database(), check_qdrant(), check_redis(), return_exceptions=True
    )
    names = ('postgresql', 'qdrant', 'redis')
    dependencies = {
        name: ('ok' if result is True else 'unavailable')
        for name, result in zip(names, checks, strict=True)
    }
    if any(value != 'ok' for value in dependencies.values()):
        raise ServiceNotReadyError(dependencies)
    return {'status': 'ready', 'message': message('ready', language), 'dependencies': dependencies}
