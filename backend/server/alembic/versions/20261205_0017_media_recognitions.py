"""P3 recoverable, household-scoped image and speech observations."""
from alembic import op
import sqlalchemy as sa

revision = '20261205_0017'
down_revision = '20261130_0016'
branch_labels = depends_on = None


def upgrade():
    op.create_table('media_recognitions',
        sa.Column('id', sa.Uuid(), primary_key=True),
        sa.Column('user_id', sa.Uuid(), sa.ForeignKey('users.id', ondelete='CASCADE'), nullable=False),
        sa.Column('household_id', sa.Uuid(), sa.ForeignKey('households.id', ondelete='CASCADE'), nullable=False),
        sa.Column('request_id', sa.String(100), nullable=False), sa.Column('fingerprint', sa.String(64), nullable=False),
        sa.Column('kind', sa.String(16), nullable=False), sa.Column('purpose', sa.String(16), nullable=False),
        sa.Column('locale', sa.String(8), nullable=False), sa.Column('language', sa.String(8), nullable=False),
        sa.Column('mime', sa.String(32), nullable=False), sa.Column('status', sa.String(20), nullable=False),
        sa.Column('revision', sa.Integer(), nullable=False), sa.Column('result_json', sa.JSON()),
        sa.Column('error_code', sa.String(64)),
        sa.Column('linked_task_id', sa.Uuid(), sa.ForeignKey('ai_tasks.id', ondelete='SET NULL')),
        sa.Column('created_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column('updated_at', sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.UniqueConstraint('user_id','household_id','request_id',name='uq_media_request'))
    op.create_index('ix_media_recognitions_household_id','media_recognitions',['household_id'])


def downgrade():
    op.drop_table('media_recognitions')
