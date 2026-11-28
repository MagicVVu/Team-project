"""Public reminder contracts. Only the scheduler can create reminders."""

from datetime import date, datetime, timezone
from typing import Literal
from uuid import UUID

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, field_validator, model_validator

Kind = Literal['expiry', 'low_stock', 'missing_information', 'daily_digest']
Status = Literal['unread', 'read', 'snoozed', 'dismissed', 'resolved']
CLOCK = r'^(?:[01][0-9]|2[0-3]):[0-5][0-9]$'


class Preferences(BaseModel):
    model_config = ConfigDict(extra='forbid')

    enabled: bool = True
    expiry: bool = True
    low_stock: bool = True
    missing_information: bool = True
    expiry_days: int = Field(default=7, ge=1, le=90)
    quiet_start: str = Field(default='22:00', pattern=CLOCK)
    quiet_end: str = Field(default='08:00', pattern=CLOCK)
    daily_limit: int = Field(default=3, ge=0, le=20)
    version: int = Field(default=0, ge=0)


class PreferenceUpdate(Preferences):
    version: int = Field(ge=0)


class ReminderItem(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: UUID
    batch_id: UUID | None
    name: str
    kind: Kind
    reason: str
    status: Status
    priority: int
    created_at: AwareDatetime
    visible_at: AwareDatetime
    snoozed_until: AwareDatetime | None
    closed_at: AwareDatetime | None

    @field_validator('created_at', 'visible_at', 'snoozed_until', 'closed_at', mode='before')
    @classmethod
    def restore_database_timezone(cls, value):
        if isinstance(value, datetime) and value.tzinfo is None:
            return value.replace(tzinfo=timezone.utc)
        return value


class ReminderPage(BaseModel):
    items: list[ReminderItem]
    next_cursor: UUID | None


class ReminderSummary(BaseModel):
    total: int
    expiry: int
    low_stock: int
    missing_information: int


class Today(BaseModel):
    items: list[ReminderItem]
    date: date
    summary: ReminderSummary | None


class ReminderUpdate(BaseModel):
    model_config = ConfigDict(extra='forbid')

    action: Literal['read', 'snooze', 'dismiss', 'resolve']
    request_id: UUID
    until: AwareDatetime | None = None

    @model_validator(mode='after')
    def valid_snooze(self):
        if (self.action == 'snooze') != (self.until is not None):
            raise ValueError('until is required only for snooze')
        if self.until is not None:
            self.until = self.until.astimezone(timezone.utc)
        return self
