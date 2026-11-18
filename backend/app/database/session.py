from collections.abc import AsyncGenerator

from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.core.config import get_settings

settings = get_settings()
engine_kwargs = {'pool_pre_ping': True}
if not settings.database_url.startswith('sqlite'):
    engine_kwargs.update(pool_size=settings.database_pool_size, max_overflow=settings.database_max_overflow)
engine = create_async_engine(settings.database_url, **engine_kwargs)
AsyncSessionLocal = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)


async def get_db() -> AsyncGenerator[AsyncSession, None]:
    async with AsyncSessionLocal() as session:
        yield session


async def check_database() -> bool:
    from sqlalchemy import text

    async with engine.connect() as connection:
        await connection.execute(text('SELECT 1'))
    return True


async def set_tenant_context(session: AsyncSession, tenant_id: str) -> None:
    """Set the transaction-local PostgreSQL RLS context after authorization."""
    from sqlalchemy import text

    await session.execute(text("SELECT set_config('app.tenant_id', :tenant_id, true)"), {'tenant_id': tenant_id})
