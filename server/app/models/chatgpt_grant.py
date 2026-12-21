"""One pending code or active ChatGPT delegation per consent."""
from sqlalchemy import ForeignKey
from sqlalchemy.orm import Mapped, mapped_column

from .base import Base


class ChatGPTGrant(Base):
    __tablename__ = "chatgpt_grants"

    # The code digest identifies the grant. Clearing challenge consumes the code.
    id: Mapped[str] = mapped_column(primary_key=True)
    agent_id: Mapped[str] = mapped_column(ForeignKey("api_tokens.id"))
    resource: Mapped[str]
    scope: Mapped[str]
    challenge: Mapped[str | None]
    expires_at: Mapped[int]  # Unix seconds, initially the code deadline
    access_hash: Mapped[str | None] = mapped_column(unique=True)
    access_until: Mapped[int | None]
    generation: Mapped[int] = mapped_column(default=0)
