"""Durable media observations, separate from inventory and execution receipts."""
from datetime import datetime
from uuid import UUID, uuid4
from sqlalchemy import DateTime, ForeignKey, Integer, JSON, String, UniqueConstraint, Uuid, func
from sqlalchemy.orm import Mapped, mapped_column
from app.database import Base


class Recognition(Base):
    __tablename__ = 'media_recognitions'
    __table_args__ = (UniqueConstraint('user_id','household_id','request_id', name='uq_media_request'),)
    id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('users.id', ondelete='CASCADE'), nullable=False)
    household_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('households.id', ondelete='CASCADE'), nullable=False, index=True)
    request_id: Mapped[str] = mapped_column(String(100), nullable=False)
    fingerprint: Mapped[str] = mapped_column(String(64), nullable=False)
    kind: Mapped[str] = mapped_column(String(16), nullable=False)
    purpose: Mapped[str] = mapped_column(String(16), nullable=False)
    locale: Mapped[str] = mapped_column(String(8), nullable=False)
    language: Mapped[str] = mapped_column(String(8), nullable=False)
    mime: Mapped[str] = mapped_column(String(32), nullable=False)
    status: Mapped[str] = mapped_column(String(20), nullable=False, default='queued')
    revision: Mapped[int] = mapped_column(Integer, nullable=False, default=1)
    result_json: Mapped[dict | None] = mapped_column(JSON)
    error_code: Mapped[str | None] = mapped_column(String(64))
    linked_task_id: Mapped[UUID | None] = mapped_column(Uuid(), ForeignKey('ai_tasks.id', ondelete='SET NULL'))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
