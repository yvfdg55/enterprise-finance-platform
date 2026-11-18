from typing import Literal

Language = Literal['ar', 'en']

MESSAGES: dict[str, dict[Language, str]] = {
    'healthy': {'en': 'Service is healthy', 'ar': 'الخدمة تعمل بشكل سليم'},
    'live': {'en': 'Service is alive', 'ar': 'الخدمة قيد التشغيل'},
    'ready': {'en': 'Service is ready', 'ar': 'الخدمة جاهزة'},
    'not_ready': {'en': 'Service is not ready', 'ar': 'الخدمة غير جاهزة'},
    'unexpected_error': {'en': 'An unexpected error occurred', 'ar': 'حدث خطأ غير متوقع'},
}


def resolve_language(header: str | None, default: Language = 'en') -> Language:
    if not header:
        return default
    for value in header.lower().split(','):
        code = value.split(';', 1)[0].strip()[:2]
        if code in ('ar', 'en'):
            return code  # type: ignore[return-value]
    return default


def message(key: str, language: Language) -> str:
    return MESSAGES.get(key, MESSAGES['unexpected_error']).get(language, MESSAGES['unexpected_error']['en'])
