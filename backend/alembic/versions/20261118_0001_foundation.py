"""Establish the Phase 1 migration baseline.

Revision ID: 20261118_0001
Revises:
Create Date: 2026-11-18
"""

from typing import Sequence, Union

from alembic import op

revision: str = '20261118_0001'
down_revision: Union[str, None] = None
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    # Domain tables are intentionally introduced in later phases.
    pass


def downgrade() -> None:
    pass
