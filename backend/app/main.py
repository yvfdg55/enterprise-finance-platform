import logging
import uuid

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware

from app.api.documents import router as documents_router
from app.api.chat import router as chat_router
from app.api.analytics import router as analytics_router
from app.api.agents import router as agents_router
from app.api.health import router as health_router
from app.api.semantic import router as semantic_router
from app.core.config import get_settings
from app.core.exceptions import service_not_ready_handler, unexpected_exception_handler, ServiceNotReadyError
from app.core.logging import configure_logging

settings = get_settings()
configure_logging(settings.log_level)
logger = logging.getLogger(__name__)


def create_app() -> FastAPI:
    application = FastAPI(title=settings.app_name, version=settings.app_version)
    application.add_middleware(
        CORSMiddleware,
        allow_origins=['*'],
        allow_credentials=False,
        allow_methods=['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'],
        allow_headers=['*'],
    )

    @application.middleware('http')
    async def request_context(request: Request, call_next):
        request_id = request.headers.get('X-Request-Id', str(uuid.uuid4()))
        response = await call_next(request)
        response.headers['X-Request-Id'] = request_id
        logger.info('%s %s %s', request.method, request.url.path, response.status_code, extra={'request_id': request_id})
        return response

    application.add_exception_handler(ServiceNotReadyError, service_not_ready_handler)
    application.add_exception_handler(Exception, unexpected_exception_handler)
    application.include_router(health_router)
    application.include_router(documents_router)
    application.include_router(semantic_router)
    application.include_router(chat_router)
    application.include_router(analytics_router)
    application.include_router(agents_router)
    return application


app = create_app()
