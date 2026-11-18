import re


def detect_language(text: str) -> str:
    if not text.strip():
        return 'unknown'
    arabic = len(re.findall(r'[\u0600-\u06FF]', text))
    latin = len(re.findall(r'[A-Za-z]', text))
    if arabic and arabic >= latin:
        return 'ar'
    if latin:
        return 'en'
    return 'unknown'
