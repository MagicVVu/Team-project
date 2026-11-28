"""Household reminder state, preferences, and durable action retries."""

from datetime import date, datetime
from uuid import UUID, uuid4

from sqlalchemy import CheckConstraint, DateTime, ForeignKey, Index, JSON, String, Uuid, text
from sqlalchemy.orm import Mapped, mapped_column

from app.database import Base


class ReminderPreference(Base):
    __tablename__ = 'reminder_preferences'
    __table_args__ = (CheckConstraint('version >= 1', name='ck_reminder_preferences_version'),)

    household_id: Mapped[UUID] = mapped_column(ForeignKey('households.id', ondelete='CASCADE'), primary_key=True)
    user_id: Mapped[UUID] = mapped_column(ForeignKey('users.id', ondelete='CASCADE'), primary_key=True)
    version: Mapped[int]
    settings_json: Mapped[dict] = mapped_column(JSON)


class Reminder(Base):
    __tablename__ = 'reminders'
    __table_args__ = (
        CheckConstraint("kind IN ('expiry','low_stock','missing_information','daily_digest')", name='ck_reminders_kind'),
        CheckConstraint("status IN ('unread','read','snoozed','dismissed','resolved')", name='ck_reminders_status'),
        CheckConstraint('priority BETWEEN 1 AND 5', name='ck_reminders_priority'),
        Index('uq_reminders_open_issue', 'household_id', 'user_id', 'issue_key', unique=True,
              postgresql_where=text('closed_at IS NULL'), sqlite_where=text('closed_at IS NULL')),
        Index('ix_reminders_page', 'household_id', 'user_id', 'visible_at', 'id'),
        Index('ix_reminders_delivery_day', 'household_id', 'user_id', 'delivery_day'),
    )

    id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True, default=uuid4)
    household_id: Mapped[UUID] = mapped_column(ForeignKey('households.id', ondelete='CASCADE'))
    user_id: Mapped[UUID] = mapped_column(ForeignKey('users.id', ondelete='CASCADE'))
    batch_id: Mapped[UUID | None] = mapped_column(ForeignKey('inventory_items.id', ondelete='SET NULL'))
    issue_key: Mapped[str] = mapped_column(String(130))
    name: Mapped[str] = mapped_column(String(200))
    kind: Mapped[str] = mapped_column(String(24))
    reason: Mapped[str] = mapped_column(String(64))
    status: Mapped[str] = mapped_column(String(16))
    priority: Mapped[int]
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    visible_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    snoozed_until: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    closed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    delivery_day: Mapped[date | None]


class ReminderAction(Base):
    __tablename__ = 'reminder_actions'
    __table_args__ = (Index('ix_reminder_actions_reminder_id', 'reminder_id'),)

    household_id: Mapped[UUID] = mapped_column(ForeignKey('households.id', ondelete='CASCADE'), primary_key=True)
    user_id: Mapped[UUID] = mapped_column(ForeignKey('users.id', ondelete='CASCADE'), primary_key=True)
    request_id: Mapped[UUID] = mapped_column(Uuid(), primary_key=True)
    reminder_id: Mapped[UUID] = mapped_column(ForeignKey('reminders.id', ondelete='CASCADE'))
    request_hash: Mapped[str] = mapped_column(String(64))
    response_json: Mapped[dict] = mapped_column(JSON)


class ReminderScan(Base):
    __tablename__ = 'reminder_scans'

    household_id: Mapped[UUID] = mapped_column(ForeignKey('households.id', ondelete='CASCADE'), primary_key=True)
    last_slot: Mapped[datetime] = mapped_column(DateTime(timezone=True))
