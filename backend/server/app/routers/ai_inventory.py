"""Internal-only, read-only endpoints for the AI P1 RemoteInventoryReader.

The service token authenticates the calling *service*, not the identity headers.
We also check that the user is active and a member of the claimed household,
and filter each resource by that household. Token configured via Compose env.
"""
from __future__ import annotations

import os
from collections import Counter
from datetime import datetime, timezone
import secrets
from typing import Literal
from uuid import UUID

from fastapi import APIRouter, Depends, Header, HTTPException, Query
from pydantic import BaseModel
from sqlalchemy import and_, func, or_, select
from sqlalchemy.orm import Session

from app.dependencies import get_db
from app.models import HouseholdMember, InventoryItem, User
from app.planning_fact_models import InventoryPlanningFacts
from app.product_models import ProductBatch, Product
from app.services.ai_inventory import IncompatibleInventory, to_p1_batch

router = APIRouter(prefix="/internal/v1/inventory", tags=["Internal AI Inventory"])


def with_risk_facts(item, profile, product_id=None):
    batch = to_p1_batch(item)
    if profile is not None and (profile.facts_json or {}).get("risk_facts"):
        from app.services.planning_facts import identity, risk_fields
        saved = profile.facts_json["risk_facts"]
        if saved["inventory_identity"] == identity(item, "risk_facts"):
            batch.update(risk_fields(item, {"risk_facts": saved["value"]}))
    if product_id is not None:
        batch['product_id'] = str(product_id)
    return batch


def _authorize(
    authorization: str | None = Header(default=None),
    x_user_id: str | None = Header(default=None),
    x_household_id: str | None = Header(default=None),
    db: Session = Depends(get_db),
) -> UUID:
    expected = os.environ.get("BACKEND_TOOL_TOKEN", "")
    if not expected or not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Invalid tool authorization")
    received = authorization[7:]
    if not received or not secrets.compare_digest(received, expected):
        raise HTTPException(status_code=401, detail="Invalid tool authorization")
    try:
        user_id = UUID(x_user_id or "")
        household_id = UUID(x_household_id or "")
    except (ValueError, AttributeError):
        raise HTTPException(status_code=404, detail="Inventory scope not found") from None
    authorized = db.scalar(
        select(HouseholdMember.user_id)
        .join(User, HouseholdMember.user_id == User.id)
        .where(
            HouseholdMember.user_id == user_id,
            HouseholdMember.household_id == household_id,
            User.is_active.is_(True),
        )
    )
    if authorized is None:
        raise HTTPException(status_code=404, detail="Inventory scope not found")
    return household_id


class QuantityGroup(BaseModel):
    product_id: UUID | None
    name: str | None
    match_scope: Literal["whole_group", "matching_members", "ungrouped"]
    count: int
    units: dict[str, int]


class QuantitySummary(BaseModel):
    household_id: UUID
    query: str
    checked_at: datetime
    total_count: int
    units: dict[str, int]
    groups: list[QuantityGroup]


class QuantitySummaryEnvelope(BaseModel):
    data: QuantitySummary


@router.get("/quantity-summary", response_model=QuantitySummaryEnvelope)
def quantity_summary(name: str = Query(min_length=1, max_length=200),
                     household_id: UUID = Depends(_authorize), db: Session = Depends(get_db)) -> dict:
    from app.assistant_language import variants
    from app.services.physical_inventory import MEASURE_UNITS
    name = name.strip()
    if not name:
        raise HTTPException(422, detail="name cannot be blank")
    terms = {value.casefold() for value in [name, *variants(name)]}

    def matches(column):
        return or_(*(func.lower(column).contains(term, autoescape=True) for term in terms))

    group_match = matches(Product.name)
    # ProductBatch.inventory_item_id is the primary key: each active object
    # contributes exactly once, even if several names and aliases match it.
    stmt = (select(Product.id, Product.name, group_match, InventoryItem.unit, func.count())
            .select_from(InventoryItem)
            .outerjoin(ProductBatch, ProductBatch.inventory_item_id == InventoryItem.id)
            .outerjoin(Product, and_(Product.id == ProductBatch.product_id, Product.household_id == household_id))
            .where(InventoryItem.household_id == household_id, InventoryItem.status == "ACTIVE",
                   or_(group_match, matches(InventoryItem.name)))
            .group_by(Product.id, Product.name, InventoryItem.unit)
            .order_by(Product.name, Product.id, InventoryItem.unit))
    groups = {}
    units = Counter()
    checked_at = datetime.now(timezone.utc)
    for product_id, title, whole, unit, count in db.execute(stmt):
        if unit in MEASURE_UNITS:
            unit = "件"
        group = groups.setdefault(product_id, {
            "product_id": str(product_id) if product_id else None, "name": title,
            "match_scope": ("whole_group" if whole else "matching_members") if product_id else "ungrouped",
            "count": 0, "units": {},
        })
        units[unit] += count
        group["count"] += count
        group["units"][unit] = group["units"].get(unit, 0) + count
    return {"data": {"household_id": str(household_id), "query": name, "checked_at": checked_at,
                     "total_count": sum(units.values()), "units": dict(units), "groups": list(groups.values())}}


@router.get("/search")
def search_batches(
    name: str | None = Query(default=None, max_length=200),
    resolve_names: bool = False,
    name_variants: list[str] | None = Query(default=None,max_length=3),
    household_id: UUID = Depends(_authorize),
    db: Session = Depends(get_db),
) -> dict:
    stmt = select(InventoryItem).where(InventoryItem.household_id == household_id)
    if name is not None:
        value = name.strip()
        if not value:
            raise HTTPException(status_code=422, detail="name cannot be blank")
        # SQLAlchemy autoescape prevents '%' and '_' from acting as LIKE wildcards.
        stmt = stmt.where(func.lower(InventoryItem.name).contains(value.lower(), autoescape=True))
    # A deterministic full result is required; fail rather than silently truncate.
    rows = db.scalars(stmt.order_by(InventoryItem.created_at.asc(), InventoryItem.id.asc()).limit(1001)).all()
    matching=None
    if resolve_names is True and name:
        from app.assistant_language import variants,LEXICON
        matching={'query':name,'match_kind':'original' if rows else 'none','lexicon_version':LEXICON['version']}
        if not rows:
            fixed=variants(name);hints=name_variants if isinstance(name_variants,list) else []
            if len(hints)>3 or any(not isinstance(v,str) or not 1<=len(v.strip())<=80 for v in hints):
                raise HTTPException(422,detail={'code':'INVALID_NAME_VARIANTS'})
            for kind,terms in (('dictionary',fixed),('model_translation',hints)):
                if not terms:continue
                from sqlalchemy import or_
                translated=select(InventoryItem).where(InventoryItem.household_id==household_id,
                    or_(*(func.lower(InventoryItem.name).contains(v.strip().lower(),autoescape=True) for v in terms)))
                rows=db.scalars(translated.order_by(InventoryItem.created_at.asc(),InventoryItem.id.asc()).limit(1001)).all()
                if rows:
                    matching['match_kind']=kind
                    break
        exact=[r for r in rows if r.name.casefold()==name.strip().casefold()]
        if exact:rows=exact
    if len(rows) > 1000:
        raise HTTPException(status_code=409, detail="Too many batches for P1 tool; narrow inventory query")
    try:
        profiles = {p.inventory_item_id: p for p in db.scalars(select(InventoryPlanningFacts)
            .where(InventoryPlanningFacts.inventory_item_id.in_([row.id for row in rows]))).all()}
        links = {link.inventory_item_id: link.product_id for link in db.scalars(select(ProductBatch)
            .join(Product).where(Product.household_id == household_id,
                ProductBatch.inventory_item_id.in_([row.id for row in rows]))).all()}
        batches = [with_risk_facts(row, profiles.get(row.id), links.get(row.id)) for row in rows]
    except IncompatibleInventory as error:
        raise HTTPException(status_code=409, detail=str(error)) from None
    return {"data": {"batches": batches,**({'name_resolution':matching} if matching else {})}}


@router.get("/batches/{batch_id}")
def get_batch(
    batch_id: UUID,
    household_id: UUID = Depends(_authorize),
    db: Session = Depends(get_db),
) -> dict:
    item = db.scalar(select(InventoryItem).where(
        InventoryItem.id == batch_id,
        InventoryItem.household_id == household_id,
    ))
    if item is None:
        raise HTTPException(status_code=404, detail="Batch not found")
    try:
        link = db.scalar(select(ProductBatch).join(Product).where(Product.household_id == household_id,
            ProductBatch.inventory_item_id == item.id))
        batch = with_risk_facts(item, db.get(InventoryPlanningFacts, item.id), link.product_id if link else None)
    except IncompatibleInventory as error:
        raise HTTPException(status_code=409, detail=str(error)) from None
    return {"data": {"batch": batch}}
