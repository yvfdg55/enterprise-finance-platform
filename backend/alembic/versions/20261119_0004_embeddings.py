"""Add embedding index records for semantic retrieval.

Revision ID: 20261119_0004
Revises: 20261118_0003
Create Date: 2026-11-19
"""
from typing import Sequence, Union

import sqlalchemy as sa
from alembic import op

revision: str = '20261119_0004'
down_revision: Union[str, None] = '20261118_0003'
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        'document_embeddings',
        sa.Column('id', sa.Uuid(), nullable=False),
        sa.Column('tenant_id', sa.Uuid(), nullable=False),
        sa.Column('document_element_id', sa.Uuid(), nullable=False),
        sa.Column('embedding_model', sa.String(length=255), nullable=False),
        sa.Column('embedding_revision', sa.String(length=255), nullable=True),
        sa.Column('embedding_version', sa.String(length=100), nullable=False),
        sa.Column('dimension', sa.Integer(), nullable=False),
        sa.Column('normalized', sa.Boolean(), nullable=False),
        sa.Column('qdrant_point_id', sa.String(length=100), nullable=False),
        sa.Column('status', sa.String(length=30), nullable=False, server_default='indexed'),
        sa.Column('indexed_at', sa.DateTime(timezone=True), nullable=True),
        sa.Column('created_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column('updated_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.ForeignKeyConstraint(['tenant_id'], ['tenants.id'], ondelete='CASCADE'),
        sa.ForeignKeyConstraint(['document_element_id'], ['document_elements.id'], ondelete='CASCADE'),
        sa.PrimaryKeyConstraint('id'),
        sa.UniqueConstraint('tenant_id', 'document_element_id', 'embedding_version', name='uq_embedding_element_version'),
    )
    op.create_index('ix_embeddings_tenant_version', 'document_embeddings', ['tenant_id', 'embedding_version'])
    op.create_index('ix_embeddings_qdrant_point', 'document_embeddings', ['qdrant_point_id'])
    if op.get_bind().dialect.name == 'postgresql':
        op.execute(sa.text('ALTER TABLE "document_embeddings" ENABLE ROW LEVEL SECURITY'))
        op.execute(sa.text('ALTER TABLE "document_embeddings" FORCE ROW LEVEL SECURITY'))
        op.execute(sa.text(
            "CREATE POLICY document_embeddings_tenant_isolation ON document_embeddings "
            "USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid) "
            "WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)"
        ))


def downgrade() -> None:
    if op.get_bind().dialect.name == 'postgresql':
        op.execute(sa.text('DROP POLICY IF EXISTS document_embeddings_tenant_isolation ON document_embeddings'))
        op.execute(sa.text('ALTER TABLE "document_embeddings" NO FORCE ROW LEVEL SECURITY'))
        op.execute(sa.text('ALTER TABLE "document_embeddings" DISABLE ROW LEVEL SECURITY'))
    op.drop_index('ix_embeddings_qdrant_point', table_name='document_embeddings')
    op.drop_index('ix_embeddings_tenant_version', table_name='document_embeddings')
    op.drop_table('document_embeddings')
