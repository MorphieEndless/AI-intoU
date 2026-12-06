"""users.token_version — session invalidation on password change

Revision ID: 0004_user_token_version
Revises: 0003_invites
Create Date: 2026-10-09
"""
from __future__ import annotations

import sqlalchemy as sa
from alembic import op

revision = "0004_user_token_version"
down_revision = "0003_invites"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # Idempotent: databases created from a metadata snapshot may already
    # carry the column — only add it when it is actually missing.
    columns = {col["name"] for col in sa.inspect(op.get_bind()).get_columns("users")}
    if "token_version" in columns:
        return
    op.add_column("users", sa.Column(
        "token_version", sa.Integer(), nullable=False, server_default="1",
    ))


def downgrade() -> None:
    with op.batch_alter_table("users") as batch:
        batch.drop_column("token_version")
