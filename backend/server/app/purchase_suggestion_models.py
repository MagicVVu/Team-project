"""Server-owned provenance for computed procurement drafts and shopping rows."""
from uuid import UUID

from sqlalchemy import ForeignKey, JSON, String, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.database import Base


class PurchaseSuggestionDraft(Base):
    __tablename__ = "purchase_suggestion_drafts"

    task_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey("ai_tasks.id", ondelete="CASCADE"), primary_key=True)
    product_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey("products.id", ondelete="CASCADE"))
    basis_version: Mapped[str] = mapped_column(String(64))


class ShoppingProductSource(Base):
    __tablename__ = "shopping_product_sources"

    shopping_item_id: Mapped[UUID] = mapped_column(
        Uuid(), ForeignKey("shopping_list_items.id", ondelete="CASCADE"), primary_key=True
    )
    product_id: Mapped[UUID] = mapped_column(Uuid(), ForeignKey("products.id", ondelete="CASCADE"), index=True)
    basis_json: Mapped[dict] = mapped_column(JSON)
