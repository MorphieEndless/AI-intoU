"""ChatGPT OAuth delegations, tied to existing agent tokens."""
import sqlalchemy as sa
from alembic import op

revision = "0004_chatgpt"
down_revision = "0003_invites"


def upgrade():
    op.create_table(
        "chatgpt_grants",
        sa.Column("id", sa.String(), primary_key=True),
        sa.Column("agent_id", sa.String(), sa.ForeignKey("api_tokens.id"), nullable=False),
        sa.Column("resource", sa.String(), nullable=False),
        sa.Column("scope", sa.String(), nullable=False),
        sa.Column("challenge", sa.String()),
        sa.Column("expires_at", sa.Integer(), nullable=False),
        sa.Column("access_hash", sa.String(), unique=True),
        sa.Column("access_until", sa.Integer()),
        sa.Column("generation", sa.Integer(), nullable=False),
    )


def downgrade():
    op.drop_table("chatgpt_grants")
