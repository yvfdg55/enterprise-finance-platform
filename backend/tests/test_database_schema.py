from uuid import uuid4

import pytest
from sqlalchemy import event, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.database.base import Base
from app.models import Customer, Department, Tenant, User


@pytest.fixture
async def db_session():
    engine = create_async_engine('sqlite+aiosqlite:///:memory:')

    @event.listens_for(engine.sync_engine, 'connect')
    def enable_sqlite_foreign_keys(dbapi_connection, _connection_record):
        cursor = dbapi_connection.cursor()
        cursor.execute('PRAGMA foreign_keys=ON')
        cursor.close()

    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(engine, expire_on_commit=False)
    async with session_factory() as session:
        yield session
    await engine.dispose()


@pytest.mark.asyncio
async def test_foreign_keys_and_composite_tenant_uniqueness(db_session):
    tenant = Tenant(name='Tenant A', slug='tenant-a', default_currency='USD')
    db_session.add(tenant)
    await db_session.flush()
    db_session.add(User(tenant_id=tenant.id, email='owner@example.test', display_name='Owner'))
    await db_session.commit()
    db_session.add(User(tenant_id=tenant.id, email='owner@example.test', display_name='Duplicate'))
    with pytest.raises(IntegrityError):
        await db_session.commit()
    await db_session.rollback()


@pytest.mark.asyncio
async def test_tenant_scoped_queries_never_mix_rows(db_session):
    tenant_a = Tenant(name='Tenant A', slug='tenant-a-2', default_currency='USD')
    tenant_b = Tenant(name='Tenant B', slug='tenant-b-2', default_currency='USD')
    db_session.add_all([tenant_a, tenant_b])
    await db_session.flush()
    db_session.add_all([
        Customer(tenant_id=tenant_a.id, external_ref='C-1', legal_name='A Customer'),
        Customer(tenant_id=tenant_b.id, external_ref='C-1', legal_name='B Customer'),
    ])
    await db_session.commit()
    rows = list((await db_session.scalars(select(Customer).where(Customer.tenant_id == tenant_a.id))).all())
    assert len(rows) == 1
    assert rows[0].legal_name == 'A Customer'
    assert all(row.tenant_id == tenant_a.id for row in rows)


@pytest.mark.asyncio
async def test_department_membership_requires_existing_tenant(db_session):
    department = Department(tenant_id=uuid4(), name='Finance', code='FIN')
    db_session.add(department)
    with pytest.raises(IntegrityError):
        await db_session.commit()
