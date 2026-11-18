from app.core.config import Settings, get_settings
from app.ingestion.storage.object_storage import LocalObjectStorage, ObjectStorage, S3ObjectStorage


def get_object_storage(settings: Settings | None = None) -> ObjectStorage:
    settings = settings or get_settings()
    if settings.object_storage_backend == 's3':
        return S3ObjectStorage(settings.object_storage_bucket, settings.object_storage_region, settings.object_storage_endpoint, settings.object_storage_access_key, settings.object_storage_secret_key)
    return LocalObjectStorage(settings.object_storage_root)


__all__ = ['LocalObjectStorage', 'ObjectStorage', 'S3ObjectStorage', 'get_object_storage']
