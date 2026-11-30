from uuid import UUID
from fastapi import APIRouter, Depends
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy.orm import Session
from app.dependencies import get_db, get_identity, Identity
from app.services import work_plans as service

router = APIRouter(prefix='/api/v1/agent/work-plans', tags=['Assistant work plans'])


class Control(BaseModel):
    model_config = ConfigDict(extra='forbid')
    household_id: UUID
    request_id: str = Field(min_length=1, max_length=100, pattern=r'^[A-Za-z0-9._:-]+$')
    expected_revision: int = Field(ge=1, strict=True)


@router.get('/{plan_id}')
def read(plan_id: UUID, household_id: UUID, db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    return service.view(db, identity, service.owned(db, identity, household_id, plan_id))


@router.post('/{plan_id}/continue')
async def advance(plan_id: UUID, body: Control, db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    try:
        return await service.control(db, identity, plan_id, body, 'continue')
    finally:
        db.rollback()


@router.post('/{plan_id}/steps/{step_id}/skip')
async def skip(plan_id: UUID, step_id: UUID, body: Control, db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    try:
        return await service.control(db, identity, plan_id, body, 'skip', step_id)
    finally:
        db.rollback()


@router.post('/{plan_id}/stop')
async def stop(plan_id: UUID, body: Control, db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    try:
        return await service.control(db, identity, plan_id, body, 'stop')
    finally:
        db.rollback()
