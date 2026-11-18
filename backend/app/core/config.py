from functools import lru_cache
from typing import Literal

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=('.env', 'backend/.env'), env_file_encoding='utf-8', extra='ignore')

    app_name: str = 'EnterpriseMind AI API'
    app_env: Literal['development', 'test', 'staging', 'production'] = 'development'
    app_version: str = '0.1.0'
    log_level: str = 'INFO'
    default_language: Literal['ar', 'en'] = 'en'
    supported_languages: str = 'ar,en'

    database_url: str = 'postgresql+asyncpg://platform_dev:platform_dev@localhost:5432/platform_dev'
    database_pool_size: int = Field(default=5, ge=1)
    database_max_overflow: int = Field(default=10, ge=0)

    qdrant_url: str = 'http://localhost:6333'
    qdrant_api_key: str | None = None
    qdrant_collection: str = 'enterprise_mind_documents'

    redis_url: str = 'redis://localhost:6379/0'
    redis_timeout_seconds: float = Field(default=2.0, gt=0)

    health_check_timeout_seconds: float = Field(default=2.0, gt=0)

    @field_validator('app_env', mode='before')
    @classmethod
    def normalize_app_env(cls, value: str) -> str:
        aliases = {'dev': 'development', 'prod': 'production', 'stage': 'staging'}
        normalized = str(value).strip().lower()
        return aliases.get(normalized, normalized)

    @property
    def languages(self) -> tuple[str, ...]:
        return tuple(language.strip() for language in self.supported_languages.split(',') if language.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
