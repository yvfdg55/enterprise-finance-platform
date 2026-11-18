"""Create the EnterpriseMind AI Phase 2 relational schema.

Revision ID: 20261118_0002
Revises: 20261118_0001
Create Date: 2026-11-18
"""

from typing import Sequence, Union

from alembic import op
from sqlalchemy import text

from app.database.base import Base
from app import models  # noqa: F401 - register all tables

revision: str = '20261118_0002'
down_revision: Union[str, None] = '20261118_0001'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None

TENANT_SCOPED_TABLES = (
    'users', 'roles', 'departments', 'user_department_memberships', 'documents',
    'document_versions', 'document_processing_jobs', 'customers', 'employees',
    'products', 'sales_records', 'financial_transactions', 'audit_logs',
    'agent_executions', 'model_configurations', 'usage_records',
)


def upgrade() -> None:
    bind = op.get_bind()
    # create_all is intentional for this first complete baseline; subsequent changes
    # must use explicit, reviewed Alembic operations.
    Base.metadata.create_all(bind=bind)
    if bind.dialect.name != 'postgresql':
        return

    for table_name in TENANT_SCOPED_TABLES:
        quoted = f'"{table_name}"'
        policy_name = f'{table_name}_tenant_isolation'
        op.execute(text(f'ALTER TABLE {quoted} ENABLE ROW LEVEL SECURITY'))
        op.execute(text(f'ALTER TABLE {quoted} FORCE ROW LEVEL SECURITY'))
        op.execute(text(
            f"CREATE POLICY {policy_name} ON {quoted} "
            "USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid) "
            "WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
        ))


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == 'postgresql':
        for table_name in reversed(TENANT_SCOPED_TABLES):
            op.execute(text(f'DROP POLICY IF EXISTS {table_name}_tenant_isolation ON "{table_name}"'))
            op.execute(text(f'ALTER TABLE "{table_name}" NO FORCE ROW LEVEL SECURITY'))
            op.execute(text(f'ALTER TABLE "{table_name}" DISABLE ROW LEVEL SECURITY'))
    Base.metadata.drop_all(bind=bind)
