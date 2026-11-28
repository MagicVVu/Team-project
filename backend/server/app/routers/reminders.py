"""Authenticated, personal reminders within the active household."""

from uuid import UUID

from fastapi import APIRouter, Depends, Query, Response
from sqlalchemy.orm import Session

from app.dependencies import Identity, get_db, get_identity
from app.reminder_schemas import PreferenceUpdate, Preferences, ReminderItem, ReminderPage, ReminderUpdate, Today
from app.services import reminders


router = APIRouter(prefix='/api/v1/households/{household_id}/reminders', tags=['Household reminders'])


@router.get('', response_model=ReminderPage)
def list_reminders(household_id: UUID, response: Response, cursor: UUID | None = None,
                   limit: int = Query(default=20, ge=1, le=100),
                   identity: Identity = Depends(get_identity), db: Session = Depends(get_db)):
    reminders.authorize(db, household_id, identity.user.id)
    response.headers['Cache-Control'] = 'no-store'
    return reminders.page(db, household_id, identity.user.id, cursor, limit)


@router.get('/today', response_model=Today)
def today_reminders(household_id: UUID, response: Response,
                    identity: Identity = Depends(get_identity), db: Session = Depends(get_db)):
    reminders.authorize(db, household_id, identity.user.id)
    response.headers['Cache-Control'] = 'no-store'
    return reminders.today(db, household_id, identity.user.id)


@router.get('/preferences', response_model=Preferences)
def read_preferences(household_id: UUID, response: Response,
                     identity: Identity = Depends(get_identity), db: Session = Depends(get_db)):
    reminders.authorize(db, household_id, identity.user.id)
    response.headers['Cache-Control'] = 'no-store'
    return reminders.preferences(db, household_id, identity.user.id)


@router.put('/preferences', response_model=Preferences)
def save_preferences(household_id: UUID, body: PreferenceUpdate, response: Response,
                     identity: Identity = Depends(get_identity), db: Session = Depends(get_db)):
    reminders.authorize(db, household_id, identity.user.id, write=True)
    result = reminders.update_preferences(db, household_id, identity.user.id, body)
    db.commit()
    response.headers['Cache-Control'] = 'no-store'
    return result


@router.patch('/{reminder_id}', response_model=ReminderItem)
def change_reminder(household_id: UUID, reminder_id: UUID, body: ReminderUpdate, response: Response,
                    identity: Identity = Depends(get_identity), db: Session = Depends(get_db)):
    reminders.authorize(db, household_id, identity.user.id, write=True)
    result = reminders.apply_action(db, household_id, identity.user.id, reminder_id, body)
    db.commit()
    response.headers['Cache-Control'] = 'no-store'
    return result
