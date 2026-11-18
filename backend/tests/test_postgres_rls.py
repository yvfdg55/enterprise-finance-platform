import os

import pytest
from sqlalchemy import text
from sqlalchemy.ext.asyncio import create_async_engine


@pytest.mark.asyncio
async def test_postgres_rls_is_enabled_when_database_is_available():
    url = os.getenv('TEST_DATABASE_URL')
    if not url:
        pytest.skip('Set TEST_DATABASE_URL to run PostgreSQL integration tests')
    engine = create_async_engine(url)
    async with engine.connect() as connection:
        dialect = connection.dialect.name
        if dialect != 'postgresql':
            pytest.skip('RLS test requires PostgreSQL')
        rows = (await connection.execute(text("SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = 'customers'"))).one()
        assert rows.relrowsecurity is True
        assert rows.relforcerowsecurity is True
    await engine.dispose()
