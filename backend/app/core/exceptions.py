from fastapi import Request
from fastapi.responses import JSONResponse
from starlette import status

from app.core.i18n import message, resolve_language


class ServiceNotReadyError(RuntimeError):
    def __init__(self, details: dict[str, str]):
        self.details = details
        super().__init__('service_not_ready')


async def service_not_ready_handler(request: Request, exc: ServiceNotReadyError) -> JSONResponse:
    language = resolve_language(request.headers.get('accept-language'))
    return JSONResponse(
        status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
        content={'status': 'not_ready', 'message': message('not_ready', language), 'dependencies': exc.details},
    )


async def unexpected_exception_handler(request: Request, exc: Exception) -> JSONResponse:
    language = resolve_language(request.headers.get('accept-language'))
    return JSONResponse(
        status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
        content={'status': 'error', 'message': message('unexpected_error', language)},
    )
