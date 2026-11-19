from __future__ import annotations

import re
from dataclasses import dataclass

from .models import QueryInfo

_ARABIC = re.compile(r'[\u0600-\u06ff]')
_SPACE = re.compile(r'\s+')


def detect_language(text: str) -> str:
    arabic = len(_ARABIC.findall(text))
    latin = len(re.findall(r'[A-Za-z]', text))
    if arabic and arabic >= latin:
        return 'ar'
    return 'en'


def normalize_query(text: str) -> str:
    text = text.strip()
    text = _SPACE.sub(' ', text)
    return text


def classify_query(text: str, language: str | None = None) -> str:
    normalized = text.lower()
    if any(word in normalized for word in ('compare', 'versus', 'difference', 'قارن', 'الفرق', 'مقارنة')):
        return 'comparative'
    if any(word in normalized for word in ('summarize', 'summary', 'لخص', 'ملخص', 'باختصار')):
        return 'summarization'
    if any(word in normalized for word in ('why', 'how', 'explain', 'لماذا', 'كيف', 'اشرح')):
        return 'analytical'
    return 'factual'


def preprocess_query(text: str) -> QueryInfo:
    normalized = normalize_query(text)
    if not normalized:
        raise ValueError('query must not be empty')
    language = detect_language(normalized)
    return QueryInfo(
        original=text, normalized=normalized, language=language,
        classification=classify_query(normalized, language),
    )


def tokenize(text: str) -> list[str]:
    return re.findall(r'[\w\u0600-\u06ff]+', text.lower(), flags=re.UNICODE)
