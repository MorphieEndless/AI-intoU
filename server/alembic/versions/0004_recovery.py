"""Single-use account recovery and session revocation."""
import sqlalchemy as sa
from alembic import op

revision = "0004_recovery"
down_revision = "0003_invites"
branch_labels = None
depends_on = None


def upgrade():
    op.add_column("users", sa.Column("session_version", sa.Integer, nullable=False, server_default="0"))
    for name in ("temporary_hash", "totp_secret", "pending_secret"):
        op.add_column("users", sa.Column(name, sa.String))
    for name in ("temporary_until", "pending_until", "totp_step"):
        op.add_column("users", sa.Column(name, sa.Integer))


def downgrade():
    with op.batch_alter_table("users") as users:
        for name in ("session_version", "temporary_hash", "totp_secret", "pending_secret",
                     "temporary_until", "pending_until", "totp_step"):
            users.drop_column(name)
