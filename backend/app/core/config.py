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
    embedding_model_name: str = 'BAAI/bge-m3'
    embedding_model_revision: str | None = None
    embedding_version: str = 'bge-m3-dense-v1'
    embedding_device: Literal['auto', 'cpu', 'cuda'] = 'auto'
    embedding_batch_size: int = Field(default=8, ge=1)
    embedding_max_length: int = Field(default=8192, ge=1)
    normalize_embeddings: bool = True
    rag_reranker_model_name: str = 'BAAI/bge-reranker-v2-m3'
    rag_reranker_device: Literal['auto', 'cpu', 'cuda'] = 'auto'
    rag_use_reranker_model: bool = False
    rag_top_k_dense: int = Field(default=20, ge=1)
    rag_top_k_bm25: int = Field(default=20, ge=1)
    rag_top_k_final: int = Field(default=8, ge=1)
    rag_min_evidence: int = Field(default=1, ge=1)
    rag_minimum_score: float = Field(default=0.15, ge=0, le=1)
    rag_context_max_chars: int = Field(default=18000, ge=1000)
    rag_generation_model: str = 'Qwen/Qwen2.5-7B-Instruct'
    rag_llm_api_base: str | None = None
    rag_llm_api_key: str | None = None
    rag_conversation_max_messages: int = Field(default=12, ge=1)

    redis_url: str = 'redis://localhost:6379/0'
    redis_timeout_seconds: float = Field(default=2.0, gt=0)

    health_check_timeout_seconds: float = Field(default=2.0, gt=0)
    upload_max_size_bytes: int = Field(default=25 * 1024 * 1024, gt=0)
    object_storage_backend: Literal['local', 's3'] = 'local'
    object_storage_root: str = '/tmp/enterprisemind-objects'
    object_storage_bucket: str = 'enterprisemind-documents'
    object_storage_endpoint: str | None = None
    object_storage_region: str = 'us-east-1'
    object_storage_access_key: str | None = None
    object_storage_secret_key: str | None = None
    malware_scanner: Literal['noop', 'clamav'] = 'noop'
    clamav_host: str = 'localhost'
    clamav_port: int = Field(default=3310, gt=0)
    ingestion_max_retries: int = Field(default=3, ge=0)
    ingestion_retry_backoff_seconds: float = Field(default=2.0, gt=0)
    ingestion_queue_backend: Literal['memory', 'redis'] = 'memory'
    ingestion_queue_name: str = 'enterprisemind:ingestion'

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
