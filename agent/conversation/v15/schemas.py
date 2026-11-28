from decimal import Decimal
from typing import Literal

from pydantic import AwareDatetime, Field, HttpUrl
from p0.schemas import Model
from p2.schemas import Level

Category = Literal["food", "household"]
Topic = Literal["storage", "opened", "label", "general"]
Locale = Literal["zh-CN", "en"]
ProductKind = Literal["packaged_food", "cleaner"]
Priority = Literal["high", "normal", "low"]


class KnowledgeQuery(Model):
    category: Category
    topic: Topic = "general"
    locale: Locale = "zh-CN"
    product_kind: ProductKind | None = None


class Source(Model):
    id: str
    title: str
    url: HttpUrl
    version: str
    applicability: str
    checked_at: AwareDatetime
    excerpt: str
    locale: Locale


class Knowledge(Model):
    status: Literal["available", "no_evidence", "unavailable"]
    reason_codes: list[str]
    sources: list[Source] = Field(default_factory=list, max_length=4)


class Forecast(Model):
    status: Literal["estimated", "insufficient_data", "no_recorded_consumption", "needs_review", "current_zero"]
    days_remaining: Decimal | None = None
    reason_codes: list[str] = Field(default_factory=list)


class Risk(Model):
    status: Literal["available", "needs_review", "unavailable"]
    level: Level = "unknown"
    priority: Priority = "normal"
    reason_codes: list[str]
    missing_information: list[str] = Field(default_factory=list)
    forecast: Forecast | None = None
    reminder_preference: Literal["summary", "review"] | None = None
    rule_versions: dict[str, str] = Field(default_factory=dict)


class Procurement(Model):
    status: Literal["suggested", "covered", "needs_review", "unavailable"]
    product_id: str | None = None
    name: str | None = None
    reason_codes: list[str]
    basis_version: str | None = None
    stock_quantity: Decimal | None = None
    stock_unit: str | None = None
    usable_quantity: Decimal | None = None
    excluded_item_ids: list[str] = Field(default_factory=list, exclude=True)
    pending_quantity: Decimal | None = None
    target_quantity: Decimal | None = None
    suggested_quantity: Decimal | None = None
    order_unit: str | None = None
    pack_size: Decimal | None = None
    rule_version: str | None = None
    checked_at: AwareDatetime | None = None
    item_version: int | None = Field(default=None, exclude=True)
    snapshot_version: str | None = Field(default=None, exclude=True)


class Advice(Model):
    object_id: str
    snapshot_version: str
    checked_at: AwareDatetime
    risk: Risk | None = None
    knowledge: Knowledge | None = None
    procurement: Procurement | None = None
