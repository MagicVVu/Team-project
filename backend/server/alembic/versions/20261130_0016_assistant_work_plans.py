"""Persist user-scoped work plans, quoted steps and continuation receipts."""
from alembic import op
import sqlalchemy as sa

revision = '20261130_0016'
down_revision = '20261128_0015'
branch_labels = depends_on = None


def upgrade():
    op.create_table('assistant_work_plans',
        sa.Column('id', sa.Uuid(), primary_key=True),
        sa.Column('user_id', sa.Uuid(), sa.ForeignKey('users.id', ondelete='CASCADE'), nullable=False),
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), nullable=False),
        sa.Column('conversation_id', sa.Uuid(), nullable=False),
        sa.Column('source_request_id', sa.String(100), nullable=False), sa.Column('source_text', sa.Text(), nullable=False),
        sa.Column('status', sa.String(24), nullable=False), sa.Column('revision', sa.Integer(), nullable=False),
        sa.Column('created_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.UniqueConstraint('user_id', 'household_id', 'source_request_id', name='uq_work_plan_source'))
    op.create_table('assistant_work_steps',
        sa.Column('id', sa.Uuid(), primary_key=True),
        sa.Column('plan_id', sa.Uuid(), sa.ForeignKey('assistant_work_plans.id', ondelete='CASCADE'), nullable=False),
        sa.Column('position', sa.Integer(), nullable=False), sa.Column('text', sa.Text(), nullable=False),
        sa.Column('parts_json', sa.JSON(), nullable=False),
        sa.Column('task_id', sa.Uuid(), sa.ForeignKey('ai_tasks.id', ondelete='SET NULL')),
        sa.Column('request_id', sa.String(100)), sa.Column('state', sa.String(24), nullable=False),
        sa.UniqueConstraint('plan_id', 'position', name='uq_work_step_position'))
    op.create_index('ix_assistant_work_steps_plan_id', 'assistant_work_steps', ['plan_id'])
    op.create_table('assistant_work_operations',
        sa.Column('id', sa.Uuid(), primary_key=True),
        sa.Column('plan_id', sa.Uuid(), sa.ForeignKey('assistant_work_plans.id', ondelete='CASCADE'), nullable=False),
        sa.Column('request_id', sa.String(100), nullable=False), sa.Column('fingerprint', sa.String(64), nullable=False),
        sa.Column('message_json', sa.JSON()), sa.Column('response_json', sa.JSON()),
        sa.UniqueConstraint('plan_id', 'request_id', name='uq_work_operation_request'))
    op.create_index('ix_assistant_work_operations_plan_id', 'assistant_work_operations', ['plan_id'])


def downgrade():
    op.drop_table('assistant_work_operations')
    op.drop_table('assistant_work_steps')
    op.drop_table('assistant_work_plans')
