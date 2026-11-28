"""Add household reminder state and a durable scan checkpoint."""

from alembic import op
import sqlalchemy as sa

revision = '20261128_0014'
down_revision = '20261122_0013'
branch_labels = depends_on = None


def upgrade():
    op.create_table(
        'reminder_preferences',
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), primary_key=True),
        sa.Column('user_id', sa.Uuid(), sa.ForeignKey('users.id', ondelete='CASCADE'), primary_key=True),
        sa.Column('version', sa.Integer(), nullable=False),
        sa.Column('settings_json', sa.JSON(), nullable=False),
        sa.CheckConstraint('version >= 1', name='ck_reminder_preferences_version'),
    )
    op.create_table(
        'reminders',
        sa.Column('id', sa.Uuid(), primary_key=True),
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), nullable=False),
        sa.Column('user_id', sa.Uuid(), sa.ForeignKey('users.id', ondelete='CASCADE'), nullable=False),
        sa.Column('batch_id', sa.Uuid(), sa.ForeignKey('inventory_items.id', ondelete='SET NULL')),
        sa.Column('issue_key', sa.String(130), nullable=False),
        sa.Column('name', sa.String(200), nullable=False),
        sa.Column('kind', sa.String(24), nullable=False),
        sa.Column('reason', sa.String(64), nullable=False),
        sa.Column('status', sa.String(16), nullable=False),
        sa.Column('priority', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.DateTime(timezone=True), nullable=False),
        sa.Column('visible_at', sa.DateTime(timezone=True)),
        sa.Column('snoozed_until', sa.DateTime(timezone=True)),
        sa.Column('closed_at', sa.DateTime(timezone=True)),
        sa.Column('delivery_day', sa.Date()),
        sa.CheckConstraint("kind IN ('expiry','low_stock','missing_information','daily_digest')", name='ck_reminders_kind'),
        sa.CheckConstraint("status IN ('unread','read','snoozed','dismissed','resolved')", name='ck_reminders_status'),
        sa.CheckConstraint('priority BETWEEN 1 AND 5', name='ck_reminders_priority'),
    )
    op.create_index('uq_reminders_open_issue', 'reminders', ['household_id', 'user_id', 'issue_key'],
                    unique=True, postgresql_where=sa.text('closed_at IS NULL'), sqlite_where=sa.text('closed_at IS NULL'))
    op.create_index('ix_reminders_page', 'reminders', ['household_id', 'user_id', 'visible_at', 'id'])
    op.create_index('ix_reminders_delivery_day', 'reminders', ['household_id', 'user_id', 'delivery_day'])
    op.create_table(
        'reminder_actions',
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), primary_key=True),
        sa.Column('user_id', sa.Uuid(), sa.ForeignKey('users.id', ondelete='CASCADE'), primary_key=True),
        sa.Column('request_id', sa.Uuid(), primary_key=True),
        sa.Column('reminder_id', sa.Uuid(), sa.ForeignKey('reminders.id', ondelete='CASCADE'), nullable=False),
        sa.Column('request_hash', sa.String(64), nullable=False),
        sa.Column('response_json', sa.JSON(), nullable=False),
    )
    op.create_index('ix_reminder_actions_reminder_id', 'reminder_actions', ['reminder_id'])
    op.create_table(
        'reminder_scans',
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), primary_key=True),
        sa.Column('last_slot', sa.DateTime(timezone=True), nullable=False),
    )


def downgrade():
    op.drop_table('reminder_scans')
    op.drop_table('reminder_actions')
    op.drop_table('reminders')
    op.drop_table('reminder_preferences')
