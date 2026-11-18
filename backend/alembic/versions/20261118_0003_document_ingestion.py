"""Add document provenance and ingestion lifecycle fields.

Revision ID: 20261118_0003
Revises: 20261118_0002
Create Date: 2026-11-18
"""

from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

revision: str = '20261118_0003'
down_revision: Union[str, None] = '20261118_0002'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def _has_column(inspector, table: str, column: str) -> bool:
    return any(item['name'] == column for item in inspector.get_columns(table))


def upgrade() -> None:
    bind = op.get_bind()
    inspector = sa.inspect(bind)
    if not _has_column(inspector, 'documents', 'detected_language'):
        op.add_column('documents', sa.Column('detected_language', sa.String(length=20), nullable=True))
    if not _has_column(inspector, 'documents', 'metadata'):
        op.add_column('documents', sa.Column('metadata', sa.JSON(), nullable=False, server_default=sa.text("'{}'")))
    for name, column in (
        ('idempotency_key', sa.Column('idempotency_key', sa.String(length=255), nullable=True)),
        ('started_at', sa.Column('started_at', sa.DateTime(timezone=True), nullable=True)),
        ('completed_at', sa.Column('completed_at', sa.DateTime(timezone=True), nullable=True)),
        ('next_attempt_at', sa.Column('next_attempt_at', sa.DateTime(timezone=True), nullable=True)),
    ):
        if not _has_column(inspector, 'document_processing_jobs', name):
            op.add_column('document_processing_jobs', column)
    inspector = sa.inspect(bind)
    if _has_column(inspector, 'document_processing_jobs', 'idempotency_key'):
        op.execute(sa.text("UPDATE document_processing_jobs SET idempotency_key = CAST(id AS VARCHAR) WHERE idempotency_key IS NULL"))
        if bind.dialect.name != 'sqlite':
            op.alter_column('document_processing_jobs', 'idempotency_key', nullable=False)
        if bind.dialect.name != 'sqlite' and not any(item.get('name') == 'uq_processing_jobs_tenant_idempotency' for item in inspector.get_unique_constraints('document_processing_jobs')):
            op.create_unique_constraint('uq_processing_jobs_tenant_idempotency', 'document_processing_jobs', ['tenant_id', 'idempotency_key'])

    inspector = sa.inspect(bind)
    if not inspector.has_table('document_elements'):
        op.create_table(
            'document_elements',
            sa.Column('id', sa.Uuid(), nullable=False),
            sa.Column('tenant_id', sa.Uuid(), nullable=False),
            sa.Column('document_version_id', sa.Uuid(), nullable=False),
            sa.Column('element_index', sa.Integer(), nullable=False),
            sa.Column('element_type', sa.String(length=40), nullable=False),
            sa.Column('content', sa.Text(), nullable=False),
            sa.Column('page_number', sa.Integer(), nullable=True),
            sa.Column('sheet_name', sa.String(length=255), nullable=True),
            sa.Column('row_number', sa.Integer(), nullable=True),
            sa.Column('column_name', sa.String(length=100), nullable=True),
            sa.Column('provenance', sa.JSON(), nullable=False, server_default=sa.text("'{}'")),
            sa.Column('created_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
            sa.Column('updated_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
            sa.ForeignKeyConstraint(['tenant_id'], ['tenants.id'], ondelete='CASCADE'),
            sa.ForeignKeyConstraint(['document_version_id'], ['document_versions.id'], ondelete='CASCADE'),
            sa.PrimaryKeyConstraint('id'),
        )
    inspector = sa.inspect(bind)
    index_names = {item['name'] for item in inspector.get_indexes('document_elements')}
    if 'ix_document_elements_tenant_version' not in index_names:
        op.create_index('ix_document_elements_tenant_version', 'document_elements', ['tenant_id', 'document_version_id'])
    if 'ix_document_elements_provenance' not in index_names:
        op.create_index('ix_document_elements_provenance', 'document_elements', ['document_version_id', 'page_number', 'sheet_name'])

    if bind.dialect.name == 'postgresql':
        op.execute(sa.text('ALTER TABLE "document_elements" ENABLE ROW LEVEL SECURITY'))
        op.execute(sa.text('ALTER TABLE "document_elements" FORCE ROW LEVEL SECURITY'))
        op.execute(sa.text(
            "DO $$ BEGIN "
            "CREATE POLICY document_elements_tenant_isolation ON document_elements "
            "USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid) "
            "WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid); "
            "EXCEPTION WHEN duplicate_object THEN NULL; END $$;"
        ))


def downgrade() -> None:
    bind = op.get_bind()
    if bind.dialect.name == 'postgresql':
        op.execute(sa.text('DROP POLICY IF EXISTS document_elements_tenant_isolation ON document_elements'))
        op.execute(sa.text('ALTER TABLE "document_elements" NO FORCE ROW LEVEL SECURITY'))
        op.execute(sa.text('ALTER TABLE "document_elements" DISABLE ROW LEVEL SECURITY'))
    inspector = sa.inspect(bind)
    if inspector.has_table('document_elements'):
        index_names = {item['name'] for item in inspector.get_indexes('document_elements')}
        if 'ix_document_elements_provenance' in index_names:
            op.drop_index('ix_document_elements_provenance', table_name='document_elements')
        if 'ix_document_elements_tenant_version' in index_names:
            op.drop_index('ix_document_elements_tenant_version', table_name='document_elements')
        op.drop_table('document_elements')
    inspector = sa.inspect(bind)
    if inspector.has_table('document_processing_jobs'):
        if bind.dialect.name == 'sqlite':
            with op.batch_alter_table('document_processing_jobs', recreate='always') as batch:
                for column in ('next_attempt_at', 'completed_at', 'started_at', 'idempotency_key'):
                    if _has_column(inspector, 'document_processing_jobs', column):
                        batch.drop_column(column)
        else:
            if any(item.get('name') == 'uq_processing_jobs_tenant_idempotency' for item in inspector.get_unique_constraints('document_processing_jobs')):
                op.drop_constraint('uq_processing_jobs_tenant_idempotency', 'document_processing_jobs', type_='unique')
            for column in ('next_attempt_at', 'completed_at', 'started_at', 'idempotency_key'):
                if _has_column(inspector, 'document_processing_jobs', column):
                    op.drop_column('document_processing_jobs', column)
    if _has_column(inspector, 'documents', 'metadata'):
        op.drop_column('documents', 'metadata')
    if _has_column(inspector, 'documents', 'detected_language'):
        op.drop_column('documents', 'detected_language')
