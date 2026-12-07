"""A bounded household overview built from the same business facts as the app."""
from collections import Counter
from decimal import Decimal
from datetime import datetime, timedelta, timezone

from fastapi import HTTPException
from sqlalchemy import select

from app.models import InventoryItem, ShoppingList, ShoppingListItem
from app.product_models import ProductBatch
from app.routers.households import membership_or_404
from app.services.planning_facts import business_zone
from app.services.product_grouping import lock_household
from app.services import p2_flags


def overview(db, household_id, user_id):
    lock_household(db, household_id)
    membership_or_404(db, household_id, user_id)
    at = datetime.now(timezone.utc)
    day = at.astimezone(business_zone()).date()
    rows = db.execute(select(InventoryItem, ProductBatch.product_id).outerjoin(ProductBatch)
        .where(InventoryItem.household_id == household_id, InventoryItem.status == 'ACTIVE')
        .order_by(InventoryItem.name, InventoryItem.id).limit(1001)).all()
    pending = db.scalars(select(ShoppingListItem).join(ShoppingList)
        .where(ShoppingList.household_id == household_id, ShoppingListItem.is_checked.is_(False))
        .order_by(ShoppingListItem.created_at.desc(), ShoppingListItem.id).limit(1001)).all()
    if len(rows) > 1000 or len(pending) > 1000:
        raise HTTPException(409, {'code': 'OVERVIEW_INCOMPLETE'})
    counts = Counter((product or item.id, item.unit) for item, product in rows)
    thresholds = {}
    for item, product in rows:
        if item.minimum_quantity > 0:
            thresholds.setdefault((product or item.id, item.unit), set()).add(item.minimum_quantity)
    low = {key for key, values in thresholds.items() if len(values) == 1 and counts[key] < next(iter(values))}
    attention, low_seen = [], set()
    expired = near = missing = 0
    inventory = []
    for item, product in rows:
        base = {'id': str(item.id), 'name': item.name, 'location': item.storage_location,
                'label_date': item.expires_on.isoformat() if item.expires_on else None}
        inventory.append(base)
        if item.expires_on is None:
            missing += 1
        elif item.expires_on < day:
            expired += 1
            attention.append({**base, 'reason': 'LABEL_DATE_PASSED', 'priority': 0})
        elif item.expires_on <= day + timedelta(days=7):
            near += 1
            attention.append({**base, 'reason': 'LABEL_DATE_NEAR', 'priority': 1})
        key = (product or item.id, item.unit)
        if key in low and key not in low_seen:
            attention.append({**base, 'reason': 'LOW_STOCK', 'priority': 2})
            low_seen.add(key)
    attention.sort(key=lambda row: (row['priority'], row['label_date'] or '', row['name'], row['id']))
    # Presentation totals do not merge object IDs, dates or product membership.
    inventory_counts = Counter((item.name, item.unit) for item, _ in rows)
    value = {'scope': {'user_id': str(user_id), 'household_id': str(household_id)}, 'checked_at': at.isoformat(),
        'total_count': len(rows), 'expired_count': expired, 'near_count': near, 'missing_date_count': missing,
        'low_stock_count': len(low), 'pending_count': len(pending), 'attention': attention[:5], 'inventory': inventory[:5],
        'shopping': [{'id': str(row.id), 'name': row.name, 'quantity': format(row.quantity, 'f'), 'unit': row.unit}
                     for row in pending[:5]]}
    if p2_flags.enabled('dialogue', household_id):
        value['inventory_counts'] = [{'name': name, 'unit': unit, 'count': count}
                                     for (name, unit), count in inventory_counts.items()]
        shopping_counts = {}
        for row in pending:
            entry = shopping_counts.setdefault((row.name, row.unit), {'quantity': Decimal(0), 'entries': 0})
            entry['quantity'] += row.quantity
            entry['entries'] += 1
        value['shopping_counts'] = [{'name': name, 'unit': unit, 'quantity': format(entry['quantity'], 'f'), 'entries': entry['entries']}
                                   for (name, unit), entry in shopping_counts.items()]
    return value
