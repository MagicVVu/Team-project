"""Public reminder contract and worker behavior with real bearer authentication."""

from datetime import date, datetime, timedelta, timezone
from uuid import uuid4

import pytest
from sqlalchemy import func, select

from test_v07_shopping import headers, state
from app.models import InventoryItem, ShoppingListItem
from app.product_models import Product, ProductBatch
from app.reminder_models import Reminder, ReminderAction, ReminderScan
from app.services import reminders


MORNING = datetime(2026, 11, 28, 1, tzinfo=timezone.utc)


@pytest.fixture(autouse=True)
def reminder_clock(monkeypatch):
    monkeypatch.setenv('V15_REMINDERS_ENABLED', 'true')
    monkeypatch.delenv('V15_HOUSEHOLD_ALLOWLIST', raising=False)
    monkeypatch.setenv('MAGICVVU_HOUSEHOLD_TIMEZONE', 'Asia/Shanghai')
    monkeypatch.setattr(reminders, 'now', lambda: MORNING)


def url(ids, home='home'):
    return f'/api/v1/households/{ids[home]}/reminders'


def add_batch(db, home, name='牛奶', **values):
    fields = {'category': '食品', 'unit': '盒', 'storage_location': '冰箱', **values}
    batch = InventoryItem(household_id=home, name=name, **fields)
    db.add(batch)
    db.flush()
    return batch


def scan(Session, home, at):
    with Session.begin() as db:
        return reminders.scan_household(db, home, at=at)


def test_silent_hours_digest_cap_and_keyset_cursor(state):
    client, Session, ids = state
    with Session.begin() as db:
        add_batch(db, ids['home'], expires_on=date(2026, 11, 27))
        add_batch(db, ids['home'], '面包', expires_on=date(2026, 11, 30))
        add_batch(db, ids['home'], '洗涤剂', category='日用品', minimum_quantity=2)
        add_batch(db, ids['home'], '豆腐')
    silent = MORNING - timedelta(hours=2)
    assert scan(Session, ids['home'], silent)
    assert not scan(Session, ids['home'], silent + timedelta(minutes=4))
    assert client.get(url(ids), headers=headers()).json()['items'] == []

    assert scan(Session, ids['home'], MORNING)
    today = client.get(url(ids) + '/today', headers=headers())
    assert today.status_code == 200, today.text
    assert today.headers['cache-control'] == 'no-store'
    assert [item['reason'] for item in today.json()['items']] == [
        'DATE_EXPIRED', 'DATE_NEAR_EXPIRY', 'STOCK_BELOW_MINIMUM']
    assert today.json()['summary'] == {'total': 4, 'expiry': 2, 'low_stock': 1, 'missing_information': 1}
    page1 = client.get(url(ids), headers=headers(), params={'limit': 2}).json()
    page2 = client.get(url(ids), headers=headers(), params={'limit': 2, 'cursor': page1['next_cursor']}).json()
    items = page1['items'] + page2['items']
    assert len({item['id'] for item in items}) == 4
    assert page2['next_cursor'] is None
    assert sum(item['kind'] == 'daily_digest' for item in items) == 1
    member_page = client.get(url(ids), headers=headers('member')).json()
    assert len(member_page['items']) == 4
    assert not ({item['id'] for item in items} & {item['id'] for item in member_page['items']})
    assert client.get(url(ids), headers=headers('member'), params={'cursor': page1['next_cursor']}).status_code == 404


def test_reminder_actions_are_scoped_and_replay_exact_results(state, monkeypatch):
    client, Session, ids = state
    with Session.begin() as db:
        batch = add_batch(db, ids['home'], expires_on=date(2026, 11, 30))
        batch_id, version = batch.id, batch.version
    assert scan(Session, ids['home'], MORNING)
    row, = client.get(url(ids) + '/today', headers=headers()).json()['items']
    endpoint = url(ids) + '/' + row['id']
    key = str(uuid4())
    update = {'action': 'snooze', 'request_id': key, 'until': (MORNING + timedelta(hours=1)).isoformat()}
    assert client.patch(endpoint, json=update).status_code == 401
    assert client.patch(endpoint, headers=headers('outsider'), json=update).status_code == 404
    assert client.patch(endpoint, headers=headers('member'), json=update).status_code == 404
    assert client.get(url(ids, 'other_home'), headers=headers()).status_code == 404
    first = client.patch(endpoint, headers=headers(), json=update)
    assert first.status_code == 200, first.text
    assert first.json()['status'] == 'snoozed'
    assert client.get(url(ids) + '/today', headers=headers()).json()['items'] == []
    assert client.patch(endpoint, headers=headers(), json={**update, 'action': 'resolve', 'until': None}).status_code == 409
    next_slot = MORNING + timedelta(hours=1)
    monkeypatch.setattr(reminders, 'now', lambda: next_slot)
    assert scan(Session, ids['home'], next_slot)
    resurfaced, = client.get(url(ids) + '/today', headers=headers()).json()['items']
    assert (resurfaced['id'], resurfaced['status']) == (row['id'], 'unread')
    assert client.patch(endpoint, headers=headers(), json=update).json() == first.json()
    assert client.patch(endpoint, headers=headers(), json={'action': 'resolve', 'request_id': str(uuid4())}).json()['status'] == 'resolved'
    assert scan(Session, ids['home'], next_slot + timedelta(minutes=15))
    assert client.get(url(ids) + '/today', headers=headers()).json()['items'] == []
    with Session() as db:
        assert db.get(InventoryItem, batch_id).version == version
        assert db.scalar(select(func.count()).select_from(ShoppingListItem)) == 0
        assert db.scalar(select(func.count()).select_from(ReminderAction)) == 2


def test_preferences_version_scope_and_per_household_rollout(state, monkeypatch):
    client, Session, ids = state
    monkeypatch.setenv('V15_HOUSEHOLD_ALLOWLIST', str(ids['home']))
    endpoint = url(ids) + '/preferences'
    original = client.get(endpoint, headers=headers()).json()
    assert (original['daily_limit'], original['version']) == (3, 0)
    updated = {**original, 'enabled': False}
    response = client.put(endpoint, headers=headers(), json=updated)
    assert response.status_code == 200, response.text
    assert response.json()['version'] == 1
    assert client.put(endpoint, headers=headers(), json=updated).json() == response.json()
    assert client.put(endpoint, headers=headers(), json={**original, 'daily_limit': 1}).status_code == 409
    assert client.get(endpoint, headers=headers('member')).json() == original
    assert client.get(url(ids, 'other_home'), headers=headers('outsider')).status_code == 404
    assert not scan(Session, ids['other_home'], MORNING)
    with Session() as db:
        assert db.get(ReminderScan, ids['other_home']) is None


def test_scan_aggregation_expiry_stages_and_atomic_retry(state, monkeypatch):
    client, Session, ids = state
    with Session.begin() as db:
        product = Product(household_id=ids['home'], name='牛奶', base_unit='盒', category='food',
                          source='test', actor_user_id=ids['owner'])
        db.add(product)
        db.flush()
        for index, unit in enumerate(('盒', '盒', '瓶')):
            batch = add_batch(db, ids['home'], unit=unit, minimum_quantity=2 if index == 0 else 0,
                              expires_on=date(2026, 11, 28))
            db.add(ProductBatch(inventory_item_id=batch.id, product_id=product.id, source='test', actor_user_id=ids['owner']))

    with Session() as db:
        assert reminders.scan_household(db, ids['home'], at=MORNING)
        db.rollback()
    assert scan(Session, ids['home'], MORNING)
    later = MORNING + timedelta(days=1)
    monkeypatch.setattr(reminders, 'now', lambda: later)
    assert scan(Session, ids['home'], later)
    assert [item['reason'] for item in client.get(url(ids) + '/today', headers=headers()).json()['items']] == ['DATE_EXPIRED'] * 3
    with Session() as db:
        rows = db.scalars(select(Reminder).where(Reminder.user_id == ids['owner'], Reminder.kind != 'daily_digest')).all()
        assert len(rows) == 6
        assert sum(row.reason == 'DATE_NEAR_EXPIRY' and row.status == 'resolved' for row in rows) == 3


def test_due_snooze_waits_through_quiet_hours(state, monkeypatch):
    client, Session, ids = state
    with Session.begin() as db:
        add_batch(db, ids['home'], expires_on=date(2026, 11, 30))
    assert scan(Session, ids['home'], MORNING)
    reminder, = client.get(url(ids) + '/today', headers=headers()).json()['items']
    quiet = MORNING + timedelta(hours=14)
    payload = {'action': 'snooze', 'request_id': str(uuid4()), 'until': quiet.isoformat()}
    assert client.patch(url(ids) + '/' + reminder['id'], headers=headers(), json=payload).status_code == 200
    assert scan(Session, ids['home'], quiet)
    monkeypatch.setattr(reminders, 'now', lambda: quiet)
    page = client.get(url(ids), headers=headers()).json()['items']
    assert next(row for row in page if row['id'] == reminder['id'])['status'] == 'snoozed'
    assert client.get(url(ids) + '/today', headers=headers()).json()['items'] == []

    after_quiet = MORNING + timedelta(hours=23)
    monkeypatch.setattr(reminders, 'now', lambda: after_quiet)
    assert scan(Session, ids['home'], after_quiet)
    resurfaced, = client.get(url(ids) + '/today', headers=headers()).json()['items']
    assert (resurfaced['id'], resurfaced['status']) == (reminder['id'], 'unread')
