"""Compute and revalidate a product suggestion against current household facts."""
import os
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_CEILING
from pathlib import Path
from uuid import uuid5

from fastapi import HTTPException
from pydantic import BaseModel, ConfigDict, Field, ValidationError
from sqlalchemy import select

from app.models import InventoryItem, ShoppingList, ShoppingListItem
from app.planning_fact_models import InventoryPlanningFacts
from app.product_models import Product, ProductBatch
from app.purchase_suggestion_models import ShoppingProductSource
from app.services import ledger, planning_facts, products, v15_flags
from app.services.ai_inventory import UNIT_CANONICAL
from app.services.physical_inventory import MAX_OBJECTS, MEASURE_UNITS


class Policy(BaseModel):
    """Deployment approval of the conservative label-based procurement policy."""
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)
    version: str = Field(min_length=1, max_length=100)
    reviewed_by: str = Field(min_length=1, max_length=100)
    categories: set[str] = Field(min_length=1)
    minimum_days_to_label: int = Field(ge=0, le=365, strict=True)


def load_policy():
    path = os.getenv("V15_PROCUREMENT_POLICY_PATH")
    if not path:
        # Explicit project-owner instruction on 2026-12-05 enables this existing
        # conservative policy by default. This is activation approval, not a
        # claim that model evaluation or food-safety certification was completed.
        return Policy(version="label-conservative-default-1",
                      reviewed_by="project-owner-feature-activation-20261205",
                      categories={"food", "household"}, minimum_days_to_label=3)
    try:
        policy = Policy.model_validate_json(Path(path).read_bytes())
        if policy.categories <= {"food", "household"}:
            return policy
    except (OSError, ValidationError):
        pass
    return None


def enabled(household_id):
    return v15_flags.enabled("procurement", household_id) and load_policy() is not None


def fail(code, status=409):
    raise HTTPException(status, {"code": code})


def amount(value):
    return format(value.normalize(), "f") if value is not None else None


@dataclass(frozen=True)
class Suggestion:
    data: dict
    pack_size: Decimal

    def stock_amount(self, order_quantity):
        quantity = order_quantity * self.pack_size
        if (order_quantity != order_quantity.to_integral_value()
                or quantity != quantity.to_integral_value() or not 0 < quantity <= MAX_OBJECTS):
            fail("PURCHASE_QUANTITY_OUT_OF_RANGE", 422)
        return quantity


def trusted_stock(item, facts, day, instant, policy, category):
    risk = facts["risk_facts"] or {}
    count = facts["stock_verification"]
    if category not in policy.categories or risk.get("category") != category:
        return "RISK_POLICY_NOT_APPLICABLE"
    if not count or instant - datetime.fromisoformat(count["checked_at"]) > timedelta(hours=24):
        return "STOCK_VERIFICATION_REQUIRED"
    if (risk.get("is_opened") is not False or item.opened_at is not None or risk.get("label_context_valid") is not True
            or risk.get("storage_condition") is None or risk["storage_condition"] != risk.get("label_storage_condition")):
        return "RISK_FACTS_REQUIRE_REVIEW"
    allowed_dates = {"use_by", "best_before"} if category == "food" else {"expiry"}
    if item.expires_on is None or risk.get("label_date_type") not in allowed_dates:
        return "LABEL_DATE_REQUIRED"
    days = (item.expires_on - day).days
    if days < 0 and risk["label_date_type"] == "best_before":
        return "LABEL_DATE_REQUIRES_REVIEW"
    if days < policy.minimum_days_to_label:
        return "EXCLUDED_BY_LABEL_WINDOW"
    return None


def pending_stock(rows, product_id, unit, links, product_sources):
    total, reasons, versions = Decimal(0), set(), []
    for row in rows:
        explicit = product_sources.get(row.id)
        linked = links.get(row.source_inventory_item_id)
        if explicit is not None and linked is not None and explicit != linked:
            reasons.add("PENDING_ASSOCIATION_UNKNOWN")
            continue
        owner = explicit or linked
        if owner is None:
            reasons.add("PENDING_ASSOCIATION_UNKNOWN")
        elif owner == product_id:
            converted = products.convert(row.quantity, row.unit, unit)
            if converted is None:
                reasons.add("PENDING_UNIT_MISMATCH")
            else:
                total += converted
                versions.append((str(row.id), amount(row.quantity), row.unit, str(row.source_inventory_item_id)))
    return total, reasons, versions


def trusted_membership(item_id, product_id, source):
    # The original singleton is tied to its own inventory ID. A name-based
    # link into a different product still requires user confirmation.
    return source != "automatic_name_grouping" or product_id == uuid5(item_id, "inventory-product")


def calculate(db, household_id, product_id, *, policy=None, instant=None):
    """Call with the household lock held, for both draft creation and commit."""
    policy = policy or load_policy()
    if policy is None:
        fail("PURCHASE_RULE_REVIEW_REQUIRED", 503)
    product = db.scalar(select(Product).where(Product.id == product_id, Product.household_id == household_id))
    if product is None:
        fail("PRODUCT_NOT_FOUND", 404)
    instant = instant or datetime.now(timezone.utc)
    day = instant.astimezone(planning_facts.business_zone()).date()
    unit = UNIT_CANONICAL.get(product.base_unit)
    reasons = set()
    if product.category not in policy.categories:
        reasons.add("RISK_POLICY_NOT_APPLICABLE")
    if unit is None or unit in MEASURE_UNITS:
        reasons.add("PRODUCT_STOCK_UNIT_UNSUPPORTED")
    member_rows = db.execute(select(InventoryItem, ProductBatch, InventoryPlanningFacts)
        .join(ProductBatch, ProductBatch.inventory_item_id == InventoryItem.id)
        .outerjoin(InventoryPlanningFacts, InventoryPlanningFacts.inventory_item_id == InventoryItem.id)
        .where(ProductBatch.product_id == product_id, InventoryItem.household_id == household_id,
               InventoryItem.status == "ACTIVE")
        .order_by(InventoryItem.id).limit(1001)).all()
    if len(member_rows) > 1000:
        fail("PLANNING_INCOMPLETE")
    if not member_rows:
        reasons.add("PRODUCT_FACTS_REQUIRED")
    stock, usable_stock = Decimal(0), Decimal(0)
    preferences, minima, versions, exclusions = {}, set(), [], []
    for item, link, stored in member_rows:
        facts = planning_facts.project(item, stored, [])
        versions.append((str(item.id), item.version, facts["facts_version"], link.source))
        if not trusted_membership(item.id, product.id, link.source):
            reasons.add("PRODUCT_MEMBERSHIP_REQUIRES_REVIEW")
        problem = trusted_stock(item, facts, day, instant, policy, product.category)
        if UNIT_CANONICAL.get(item.unit) != unit or item.quantity is None:
            reasons.add("PRODUCT_STOCK_UNIT_MISMATCH")
        else:
            stock += item.quantity
            if item.minimum_quantity > 0:
                minima.add(item.minimum_quantity)
            if not problem:
                usable_stock += item.quantity
        if problem == "EXCLUDED_BY_LABEL_WINDOW":
            exclusions.append(str(item.id))
        elif problem:
            reasons.add(problem)
        if preference := facts["preferences"]:
            # These are explicit product-member settings. Differing attestations require reconciliation.
            comparable = {key: preference.get(key) for key in ("minimum_stock", "order_unit", "pack_size")}
            preferences[ledger.digest(comparable)] = comparable
    if len(preferences) > 1 or (not preferences and len(minima) > 1):
        reasons.add("PRODUCT_PREFERENCES_CONFLICT")
    preference = next(iter(preferences.values()), {})
    target = preference.get("minimum_stock")
    target = Decimal(target) if target is not None else next(iter(minima)) if len(minima) == 1 else None
    if target is None:
        reasons.add("PRODUCT_TARGET_REQUIRED")
    order_unit = preference.get("order_unit") or unit
    pack_size = Decimal(preference.get("pack_size") or 1)
    if order_unit in MEASURE_UNITS or pack_size != pack_size.to_integral_value():
        reasons.add("ORDER_PACKAGE_UNSUPPORTED")

    pending_rows = db.scalars(select(ShoppingListItem).join(ShoppingList)
        .where(ShoppingList.household_id == household_id, ShoppingListItem.is_checked.is_(False))
        .order_by(ShoppingListItem.id).limit(10001)).all()
    if len(pending_rows) > 10000:
        fail("PLANNING_INCOMPLETE")
    stock_ids = [row.source_inventory_item_id for row in pending_rows if row.source_inventory_item_id]
    associated = db.execute(select(ProductBatch.inventory_item_id, ProductBatch.product_id, ProductBatch.source).join(InventoryItem)
        .join(Product, Product.id == ProductBatch.product_id).where(InventoryItem.household_id == household_id,
            Product.household_id == household_id, ProductBatch.inventory_item_id.in_(stock_ids))).all()
    links = {item_id: product_id for item_id, product_id, source in associated
             if trusted_membership(item_id, product_id, source)}
    explicit = dict(db.execute(select(ShoppingProductSource.shopping_item_id, ShoppingProductSource.product_id)
        .join(Product).where(Product.household_id == household_id,
            ShoppingProductSource.shopping_item_id.in_([row.id for row in pending_rows]))).all())
    pending, pending_reasons, pending_versions = pending_stock(pending_rows, product.id, unit, links, explicit)
    reasons.update(pending_reasons)
    status, suggested = "needs_review", None
    if not reasons:
        gap = max(Decimal(0), target - usable_stock - pending)
        suggested = (gap / pack_size).to_integral_value(rounding=ROUND_CEILING)
        if suggested * pack_size > MAX_OBJECTS:
            suggested = None
            reasons.add("PURCHASE_QUANTITY_OUT_OF_RANGE")
        else:
            status = "suggested" if suggested else "covered"
            reasons.add("TARGET_SHORTFALL" if suggested else "TARGET_COVERED")
    basis = ledger.digest([str(product.id), product.version, day.isoformat(), versions,
        pending_versions, preference, amount(target), sorted(reasons), exclusions, policy.model_dump(mode="json") | {
            "categories": sorted(policy.categories)}])
    return Suggestion({"product_id": str(product.id), "name": product.name, "status": status,
        "reason_codes": sorted(reasons | ({"EXCLUDED_BY_LABEL_WINDOW"} if exclusions else set())),
        "basis_version": basis, "stock_quantity": amount(stock), "usable_quantity": amount(usable_stock),
        "excluded_item_ids": exclusions,
        "stock_unit": unit, "pending_quantity": amount(pending), "target_quantity": amount(target),
        "suggested_quantity": amount(suggested), "order_unit": order_unit, "pack_size": amount(pack_size),
        "checked_at": instant.isoformat(), "rule_version": policy.version}, pack_size)
