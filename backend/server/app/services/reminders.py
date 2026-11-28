"""Generate and deliver reminder episodes from registered inventory facts."""

from collections import defaultdict
from dataclasses import dataclass
from datetime import time, timedelta
from uuid import UUID

from fastapi import HTTPException
from sqlalchemy import and_, func, or_, select

from app.models import HouseholdMember, InventoryItem, User
from app.product_models import Product, ProductBatch
from app.reminder_models import Reminder, ReminderAction, ReminderPreference, ReminderScan
from app.reminder_schemas import Preferences, ReminderItem, ReminderPage, ReminderSummary, Today
from app.routers.households import lock_household, membership_or_404
from app.services.ai_inventory import UNIT_CANONICAL
from app.services.planning_facts import aware, business_zone, digest, now
from app.services.product_grouping import category
from app.services.v15_flags import enabled


DELIVERABLE = ('unread', 'read', 'snoozed')
KINDS = ('expiry', 'low_stock', 'missing_information')


@dataclass(frozen=True)
class Issue:
    key: str
    batch_id: UUID | None
    name: str
    kind: str
    reason: str
    priority: int


def fail(code, status=409):
    raise HTTPException(status, {'code': code})


def authorize(db, household_id, user_id, *, write=False):
    if write:
        lock_household(db, household_id)
    membership_or_404(db, household_id, user_id)
    if not enabled('reminders', household_id):
        fail('REMINDERS_UNAVAILABLE', 404)


def preference_value(row):
    return Preferences.model_validate({**row.settings_json, 'version': row.version}) if row else Preferences()


def preferences(db, household_id, user_id):
    return preference_value(db.get(ReminderPreference, (household_id, user_id)))


def update_preferences(db, household_id, user_id, body):
    row = db.get(ReminderPreference, (household_id, user_id))
    current = preference_value(row)
    values = body.model_dump(exclude={'version'})
    if current.model_dump(exclude={'version'}) == values:
        return current
    if current.version != body.version:
        fail('REMINDER_PREFERENCES_CHANGED')
    if row is None:
        row = ReminderPreference(household_id=household_id, user_id=user_id)
        db.add(row)
    row.settings_json = values
    row.version = current.version + 1
    return preference_value(row)


def scoped(household_id, user_id):
    return (Reminder.household_id == household_id, Reminder.user_id == user_id)


def page(db, household_id, user_id, cursor, limit):
    filters = [*scoped(household_id, user_id), Reminder.visible_at <= now()]
    if cursor is not None:
        anchor = db.scalar(select(Reminder).where(*filters, Reminder.id == cursor))
        if anchor is None:
            fail('REMINDER_CURSOR_NOT_FOUND', 404)
        filters.append(or_(Reminder.visible_at < anchor.visible_at,
                           and_(Reminder.visible_at == anchor.visible_at, Reminder.id < anchor.id)))
    rows = list(db.scalars(select(Reminder).where(*filters).order_by(
        Reminder.visible_at.desc(), Reminder.id.desc()).limit(limit + 1)))
    return ReminderPage(items=[ReminderItem.model_validate(row) for row in rows[:limit]],
                        next_cursor=rows[limit - 1].id if len(rows) > limit else None)


def ready_to_deliver(row, at):
    return row.status in DELIVERABLE and (row.snoozed_until is None or aware(row.snoozed_until) <= at)


def today(db, household_id, user_id, *, at=None):
    at = at or now()
    day = at.astimezone(business_zone()).date()
    response = Today(date=day, items=[], summary=None)
    settings = preferences(db, household_id, user_id)
    if not settings.enabled:
        return response
    filters = (*scoped(household_id, user_id), Reminder.closed_at.is_(None))
    digest_row = db.scalar(select(Reminder).where(*filters, Reminder.issue_key == f'digest:{day}',
                                                 Reminder.visible_at <= at))
    active_kinds = [kind for kind in KINDS if getattr(settings, kind)]
    individual = (Reminder.kind.in_(active_kinds), Reminder.status.in_(('unread', 'read')))
    rows = db.scalars(select(Reminder).where(*filters, *individual, Reminder.delivery_day == day,
                                            Reminder.visible_at <= at).order_by(Reminder.priority, Reminder.id))
    response.items = [ReminderItem.model_validate(row) for row in rows]
    if digest_row is not None and digest_row.status in ('unread', 'read'):
        counts = dict(db.execute(select(Reminder.kind, func.count()).where(*filters, *individual)
                                 .group_by(Reminder.kind)).all())
        response.summary = ReminderSummary(total=sum(counts.values()), **{kind: counts.get(kind, 0) for kind in KINDS})
    return response


def apply_action(db, household_id, user_id, reminder_id, body, *, at=None):
    at = at or now()
    key = (household_id, user_id, body.request_id)
    fingerprint = digest({'id': reminder_id, 'body': body.model_dump(mode='json')})
    previous = db.get(ReminderAction, key)
    if previous is not None:
        if previous.request_hash != fingerprint:
            fail('REMINDER_REQUEST_ID_CONFLICT')
        return ReminderItem.model_validate(previous.response_json)
    row = db.scalar(select(Reminder).where(*scoped(household_id, user_id), Reminder.id == reminder_id,
                                          Reminder.visible_at <= at))
    if row is None:
        fail('REMINDER_NOT_FOUND', 404)
    if row.closed_at is not None or row.status not in DELIVERABLE:
        fail('REMINDER_CLOSED')
    if body.action == 'snooze':
        if not at < body.until <= at + timedelta(days=30):
            fail('REMINDER_SNOOZE_OUT_OF_RANGE', 422)
        row.status, row.snoozed_until = 'snoozed', body.until
    elif body.action in ('dismiss', 'resolve'):
        row.status = 'dismissed' if body.action == 'dismiss' else 'resolved'
        row.snoozed_until = None
    elif row.status == 'unread':
        row.status = 'read'
    result = ReminderItem.model_validate(row)
    db.add(ReminderAction(household_id=household_id, user_id=user_id, request_id=body.request_id,
                          reminder_id=reminder_id, request_hash=fingerprint, response_json=result.model_dump(mode='json')))
    return result


def inventory_issues(db, household_id, day):
    rows = db.execute(select(InventoryItem, Product).outerjoin(
        ProductBatch, InventoryItem.id == ProductBatch.inventory_item_id).outerjoin(
        Product, and_(Product.id == ProductBatch.product_id, Product.household_id == household_id)).where(
        InventoryItem.household_id == household_id, InventoryItem.status != 'REVERSED',
        or_(InventoryItem.status == 'ACTIVE', InventoryItem.minimum_quantity > 0)).order_by(InventoryItem.id))
    issues, expiry, groups = [], [], defaultdict(list)
    for batch, product in rows:
        unit = UNIT_CANONICAL.get(batch.unit)
        if unit is not None:
            group_key = f'product:{product.id}' if product else f'batch:{batch.id}'
            groups[(group_key, unit)].append((batch, product.name if product else batch.name))
        if batch.status != 'ACTIVE':
            continue
        if batch.expires_on is not None:
            remaining = (batch.expires_on - day).days
            reason, priority = ('DATE_EXPIRED', 1) if remaining < 0 else ('DATE_NEAR_EXPIRY', 2)
            issue = Issue(f'expiry:{batch.id}:{batch.expires_on}:{reason}', batch.id, batch.name, 'expiry', reason, priority)
            expiry.append((remaining, issue))
        elif category(batch.category) == 'food':
            issues.append(Issue(f'missing:{batch.id}:expiry', batch.id, batch.name, 'missing_information', 'FOOD_EXPIRY_MISSING', 4))
        if not (batch.storage_location or '').strip():
            issues.append(Issue(f'missing:{batch.id}:location', batch.id, batch.name, 'missing_information', 'STORAGE_LOCATION_MISSING', 4))
    for (group_key, unit), group in groups.items():
        minimum = max(batch.minimum_quantity for batch, _ in group)
        active = [entry for entry in group if entry[0].status == 'ACTIVE']
        if len(active) < minimum:
            batch, name = (active or group)[0]
            issues.append(Issue(f'low:{group_key}:{unit}', batch.id, name, 'low_stock', 'STOCK_BELOW_MINIMUM', 3))
    return issues, expiry


def in_quiet_hours(settings, wall_time):
    start = time.fromisoformat(settings.quiet_start)
    end = time.fromisoformat(settings.quiet_end)
    if start > end:
        return wall_time >= start or wall_time < end
    return start <= wall_time < end


def new_reminder(db, household_id, user_id, issue, at):
    row = Reminder(household_id=household_id, user_id=user_id, batch_id=issue.batch_id, issue_key=issue.key,
                   name=issue.name, kind=issue.kind, reason=issue.reason, priority=issue.priority,
                   status='unread', created_at=at)
    db.add(row)
    return row


def reconcile_recipient(db, household_id, user_id, settings, conditions, existing, delivered, at, local):
    day = local.date()
    digest_key = f'digest:{day}'
    for key, row in existing.items():
        if key not in conditions and key != digest_key:
            row.closed_at = at
            if row.status in DELIVERABLE:
                row.status, row.snoozed_until = 'resolved', None

    if not settings.enabled:
        return
    # Record all open issues independently of today's delivery allowance so
    # overflow remains eligible for the digest and later scans.
    candidates = []
    for key, issue in conditions.items():
        if not getattr(settings, issue.kind):
            continue
        row = existing.get(key)
        if row is None:
            row = new_reminder(db, household_id, user_id, issue, at)
        row.batch_id, row.name = issue.batch_id, issue.name
        if ready_to_deliver(row, at):
            candidates.append(row)
    if in_quiet_hours(settings, local.time()):
        return

    for row in sorted(candidates, key=lambda row: (row.priority, aware(row.created_at), row.issue_key)):
        if row.visible_at is not None and row.status != 'snoozed':
            continue
        if row.delivery_day != day:
            if delivered >= settings.daily_limit:
                continue
            delivered += 1
            row.delivery_day = day
        row.visible_at = row.visible_at or at
        row.status, row.snoozed_until = 'unread', None

    digest_row = existing.get(digest_key)
    if digest_row is not None and digest_row.status == 'snoozed' and ready_to_deliver(digest_row, at):
        digest_row.status, digest_row.snoozed_until = 'unread', None
    active = any(row.status in ('unread', 'read') for row in candidates)
    if active and local.time() >= time(9) and digest_row is None:
        issue = Issue(digest_key, None, 'Daily summary', 'daily_digest', 'DAILY_SUMMARY', 5)
        new_reminder(db, household_id, user_id, issue, at).visible_at = at


def scan_household(db, household_id, *, at=None):
    """Process one slot atomically. The caller commits or rolls back the whole household."""
    if not enabled('reminders', household_id):
        return False
    lock_household(db, household_id)
    at = aware(at or now())
    slot = at.replace(minute=at.minute // 15 * 15, second=0, microsecond=0)
    checkpoint = db.get(ReminderScan, household_id)
    if checkpoint is not None and aware(checkpoint.last_slot) >= slot:
        return False
    local = at.astimezone(business_zone())
    users = db.scalars(select(HouseholdMember.user_id).join(User, User.id == HouseholdMember.user_id).where(
        HouseholdMember.household_id == household_id, User.is_active.is_(True))).all()
    prefs = {row.user_id: preference_value(row) for row in db.scalars(select(ReminderPreference).where(
        ReminderPreference.household_id == household_id, ReminderPreference.user_id.in_(users)))}
    existing = defaultdict(dict)
    for row in db.scalars(select(Reminder).where(Reminder.household_id == household_id,
            Reminder.user_id.in_(users), Reminder.closed_at.is_(None))):
        existing[row.user_id][row.issue_key] = row
    delivered = dict(db.execute(select(Reminder.user_id, func.count()).where(Reminder.household_id == household_id,
        Reminder.delivery_day == local.date(), Reminder.user_id.in_(users)).group_by(Reminder.user_id)).all())
    regular, expiry = inventory_issues(db, household_id, local.date())
    for user_id in users:
        settings = prefs.get(user_id) or Preferences()
        conditions = {issue.key: issue for issue in regular}
        conditions.update((issue.key, issue) for remaining, issue in expiry if remaining <= settings.expiry_days)
        reconcile_recipient(db, household_id, user_id, settings, conditions, existing[user_id], delivered.get(user_id, 0), at, local)
    if checkpoint is None:
        db.add(ReminderScan(household_id=household_id, last_slot=slot))
    else:
        checkpoint.last_slot = slot
    return True
