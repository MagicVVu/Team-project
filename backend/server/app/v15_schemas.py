"""Public wire types for V1.5 advice and computed procurement."""
from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, HttpUrl, field_validator


class KnowledgeSource(BaseModel):
    id: str
    title: str
    url: HttpUrl
    version: str
    applicability: str
    checked_at: datetime
    excerpt: str
    locale: Literal["en", "zh-CN"]

    @field_validator("url")
    @classmethod
    def https_only(cls, url):
        if url.scheme != "https" or url.username or url.password:
            raise ValueError("Evidence requires a public HTTPS source")
        return url


class KnowledgeEvidence(BaseModel):
    status: Literal["available", "no_evidence", "unavailable"]
    reason_codes: list[str] = Field(default_factory=list, max_length=30)
    sources: list[KnowledgeSource] = Field(default_factory=list, max_length=10)


class ItemKnowledge(BaseModel):
    object_id: UUID
    snapshot_version: str
    checked_at: datetime
    knowledge: KnowledgeEvidence


class PurchaseSuggestion(BaseModel):
    product_id: UUID
    name: str
    status: Literal["suggested", "covered", "needs_review"]
    reason_codes: list[str]
    basis_version: str
    stock_quantity: str | None
    usable_quantity: str | None
    excluded_item_ids: list[UUID]
    stock_unit: str | None
    pending_quantity: str | None
    target_quantity: str | None
    suggested_quantity: str | None
    order_unit: str | None
    pack_size: str
    checked_at: datetime
    rule_version: str


class PurchaseSuggestionPage(BaseModel):
    items: list[PurchaseSuggestion]
    next_offset: int | None


class PurchaseDraftRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    product_id: UUID
    basis_version: str = Field(pattern=r"^[a-f0-9]{64}$")
    request_id: str = Field(min_length=1, max_length=100, pattern=r"^[A-Za-z0-9._:-]+$")
