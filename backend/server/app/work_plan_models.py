"""Durable ordering and receipts around existing AI tasks; no parallel write engine."""
from datetime import datetime
from uuid import UUID, uuid4
from sqlalchemy import DateTime, ForeignKey, Integer, JSON, String, Text, UniqueConstraint, Uuid, func
from sqlalchemy.orm import Mapped, mapped_column
from app.database import Base


class WorkPlan(Base):
    __tablename__ = 'assistant_work_plans'
    __table_args__ = (UniqueConstraint('user_id', 'household_id', 'source_request_id', name='uq_work_plan_source'),)
    id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True, default=uuid4)
    user_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('users.id', ondelete='CASCADE'))
    household_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('households.id', ondelete='CASCADE'))
    conversation_id: Mapped[UUID] = mapped_column(Uuid())
    source_request_id: Mapped[str] = mapped_column(String(100))
    source_text: Mapped[str] = mapped_column(Text)
    status: Mapped[str] = mapped_column(String(24), default='active')
    revision: Mapped[int] = mapped_column(Integer, default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())


class WorkStep(Base):
    __tablename__ = 'assistant_work_steps'
    __table_args__ = (UniqueConstraint('plan_id', 'position', name='uq_work_step_position'),)
    id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True, default=uuid4)
    plan_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('assistant_work_plans.id', ondelete='CASCADE'), index=True)
    position: Mapped[int] = mapped_column(Integer)
    text: Mapped[str] = mapped_column(Text)
    parts_json: Mapped[list] = mapped_column(JSON)
    task_id: Mapped[UUID | None] = mapped_column(Uuid(), ForeignKey('ai_tasks.id', ondelete='SET NULL'))
    request_id: Mapped[str | None] = mapped_column(String(100))
    state: Mapped[str] = mapped_column(String(24), default='queued')


class WorkOperation(Base):
    __tablename__ = 'assistant_work_operations'
    __table_args__ = (UniqueConstraint('plan_id', 'request_id', name='uq_work_operation_request'),)
    id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True, default=uuid4)
    plan_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey('assistant_work_plans.id', ondelete='CASCADE'), index=True)
    request_id: Mapped[str] = mapped_column(String(100))
    fingerprint: Mapped[str] = mapped_column(String(64))
    message_json: Mapped[dict | None] = mapped_column(JSON)
    response_json: Mapped[dict | None] = mapped_column(JSON)
