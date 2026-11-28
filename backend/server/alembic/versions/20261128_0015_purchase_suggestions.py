"""Add durable server provenance for computed purchase suggestions."""
import sqlalchemy as sa
from alembic import op


revision = "20261128_0015"
down_revision = "20261128_0014"
branch_labels = None
depends_on = None


def upgrade():
    op.create_table(
        "purchase_suggestion_drafts",
        sa.Column("task_id", sa.Uuid(), sa.ForeignKey("ai_tasks.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("product_id", sa.Uuid(), sa.ForeignKey("products.id", ondelete="CASCADE"), nullable=False),
        sa.Column("basis_version", sa.String(64), nullable=False),
    )
    op.create_table(
        "shopping_product_sources",
        sa.Column("shopping_item_id", sa.Uuid(), sa.ForeignKey("shopping_list_items.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("product_id", sa.Uuid(), sa.ForeignKey("products.id", ondelete="CASCADE"), nullable=False),
        sa.Column("basis_json", sa.JSON(), nullable=False),
    )
    op.create_index("ix_shopping_product_sources_product_id", "shopping_product_sources", ["product_id"])


def downgrade():
    op.drop_table("shopping_product_sources")
    op.drop_table("purchase_suggestion_drafts")
