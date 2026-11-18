from __future__ import annotations

import asyncio
from datetime import date, datetime, timezone
from decimal import Decimal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.database.session import AsyncSessionLocal
from app.models import (
    AuditLog, Customer, Department, Document, DocumentVersion, Employee,
    FinancialTransaction, ModelConfiguration, Permission, Product, Role,
    RolePermission, SalesRecord, SubscriptionPlan, Tenant, UsageRecord, User,
    UserDepartmentMembership,
)


async def seed_demo_data(session: AsyncSession) -> None:
    plan = (await session.scalars(select(SubscriptionPlan).where(SubscriptionPlan.code == 'professional'))).first()
    if plan is None:
        plan = SubscriptionPlan(code='professional', name='Professional', monthly_price=Decimal('499.00'), limits={'users': 100, 'documents_per_month': 10000})
        session.add(plan)
        await session.flush()

    permission_codes = ('documents.read', 'analytics.read', 'agents.run', 'audit.read')
    permissions = []
    for code in permission_codes:
        permission = (await session.scalars(select(Permission).where(Permission.code == code))).first()
        if permission is None:
            permission = Permission(code=code, description=f'Synthetic permission: {code}')
            session.add(permission)
        permissions.append(permission)
    await session.flush()

    for slug, name, currency in (('acme-finance', 'Acme Finance Demo', 'USD'), ('nile-retail', 'Nile Retail Demo', 'EGP')):
        tenant = (await session.scalars(select(Tenant).where(Tenant.slug == slug))).first()
        if tenant is not None:
            continue
        tenant = Tenant(name=name, slug=slug, default_currency=currency, settings={'seeded': True, 'locale': 'ar,en'})
        session.add(tenant)
        await session.flush()
        role = Role(tenant_id=tenant.id, name='Finance Analyst', description='Read-only finance analysis', is_system=True, permissions=permissions[:3])
        admin_role = Role(tenant_id=tenant.id, name='Tenant Administrator', description='Tenant administration and audit access', is_system=True, permissions=permissions)
        session.add_all([role, admin_role])
        await session.flush()
        user = User(tenant_id=tenant.id, role_id=role.id, external_subject=f'seed:{slug}:analyst', email=f'analyst@{slug}.example', display_name='Synthetic Finance Analyst', locale='ar' if currency == 'EGP' else 'en')
        admin = User(tenant_id=tenant.id, role_id=admin_role.id, external_subject=f'seed:{slug}:admin', email=f'admin@{slug}.example', display_name='Synthetic Tenant Admin', locale='en')
        department = Department(tenant_id=tenant.id, name='Finance', code='FIN')
        session.add_all([user, admin, department])
        await session.flush()
        session.add_all([
            UserDepartmentMembership(tenant_id=tenant.id, user_id=user.id, department_id=department.id, is_primary=True),
            UserDepartmentMembership(tenant_id=tenant.id, user_id=admin.id, department_id=department.id, is_primary=True),
        ])
        customer = Customer(tenant_id=tenant.id, external_ref='CUST-001', legal_name='Synthetic Customer LLC', email='customer@example.test')
        employee = Employee(tenant_id=tenant.id, department_id=department.id, employee_number='EMP-001', full_name='Synthetic Employee', job_title='FP&A Analyst', hired_on=date(2024, 1, 15))
        product = Product(tenant_id=tenant.id, sku='SKU-001', name='Enterprise Analytics License', category='Software', unit_price=Decimal('1200.00'), currency=currency)
        session.add_all([customer, employee, product])
        await session.flush()
        document = Document(tenant_id=tenant.id, owner_id=user.id, title='Synthetic Monthly Finance Pack', document_type='pdf', status='searchable', classification='confidential')
        session.add(document)
        await session.flush()
        version = DocumentVersion(tenant_id=tenant.id, document_id=document.id, version_number=1, object_uri=f's3://synthetic/{tenant.id}/finance-pack.pdf', checksum_sha256='0' * 64, status='indexed', size_bytes=4096, parser_version='seed-1')
        session.add(version)
        await session.flush()
        model = ModelConfiguration(tenant_id=tenant.id, name='Default grounded model', provider='synthetic', model_name='synthetic-grounded-v1', configuration={'temperature': 0, 'no_training': True})
        session.add(model)
        await session.flush()
        session.add_all([
            SalesRecord(tenant_id=tenant.id, customer_id=customer.id, product_id=product.id, invoice_number='INV-001', sold_on=date(2026, 1, 31), quantity=Decimal('2'), unit_price=product.unit_price, total_amount=Decimal('2400.00'), currency=currency),
            FinancialTransaction(tenant_id=tenant.id, customer_id=customer.id, employee_id=employee.id, product_id=product.id, external_ref='TX-001', transaction_type='sale', amount=Decimal('2400.00'), currency=currency, occurred_at=datetime.now(timezone.utc), description='Synthetic sale'),
            AuditLog(tenant_id=tenant.id, actor_user_id=admin.id, action='seed.created', resource_type='tenant', resource_id=tenant.id, outcome='success', event_metadata={'synthetic': True}),
            UsageRecord(tenant_id=tenant.id, subscription_plan_id=plan.id, usage_type='documents_indexed', quantity=Decimal('1'), unit='document', period_start=date(2026, 1, 1), period_end=date(2026, 1, 31), usage_metadata={'synthetic': True}),
        ])
    await session.commit()


async def main() -> None:
    async with AsyncSessionLocal() as session:
        await seed_demo_data(session)


if __name__ == '__main__':
    asyncio.run(main())
