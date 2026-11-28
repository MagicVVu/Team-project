"""Limit each user to one household membership."""
from alembic import op

revision = "20261122_0013"
down_revision = "20261029_0012"
branch_labels = depends_on = None


def upgrade():
    # Existing multi-household accounts must be reconciled before this upgrade.
    op.drop_index("ix_household_members_user_id", table_name="household_members")
    op.create_index("ix_household_members_user_id", "household_members", ["user_id"], unique=True)


def downgrade():
    op.drop_index("ix_household_members_user_id", table_name="household_members")
    op.create_index("ix_household_members_user_id", "household_members", ["user_id"])
