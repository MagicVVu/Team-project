"""Household-scoped endpoints for product advice, draft creation and evidence."""
from datetime import datetime, timedelta, timezone
import re
from typing import Literal
from uuid import UUID

import httpx
from fastapi import APIRouter, Depends, Header, HTTPException, Query, Response
from pydantic import ValidationError
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from app import assistant_language
from app.dependencies import Identity, get_db, get_identity
from app.models import AIDraft, AITask, InventoryItem
from app.planning_fact_models import InventoryPlanningFacts
from app.product_models import Product, ProductBatch
from app.purchase_suggestion_models import PurchaseSuggestionDraft
from app.routers.agent_gateway import response_for
from app.routers.ai_inventory import _authorize
from app.routers.households import membership_or_404
from app.services import autonomous, draft_execution, ledger, planning_facts, purchase_suggestions, v15_flags
from app.services.product_grouping import lock_household
from app.v15_schemas import ItemKnowledge, KnowledgeEvidence, PurchaseDraftRequest, PurchaseSuggestionPage

router = APIRouter(tags=["V1.5 Household advice"])
HOUSEHOLDS = "/api/v1/households/{household_id}"
CLEANER = re.compile(r"清洁剂|洗洁精|洗衣液|洁厕|消毒|漂白|洗涤|\b(?:cleaners?|detergent|disinfectant|bleach)\b", re.I)
PACKAGED = re.compile(r"包装|罐头|袋装|盒装|瓶装|\b(?:packaged|canned|bottled|carton)\b", re.I)


@router.get('/internal/v1/v15/household-overview')
def household_overview(response: Response, x_user_id: str = Header(), household_id: UUID = Depends(_authorize),
                       db: Session = Depends(get_db)):
    from app.services.butler import overview
    response.headers['Cache-Control'] = 'no-store'
    return {'data': overview(db, household_id, UUID(x_user_id))}


def procurement_scope(db, household_id, user_id):
    if not purchase_suggestions.enabled(household_id):
        purchase_suggestions.fail("PURCHASE_SUGGESTIONS_UNAVAILABLE", 404)
    lock_household(db, household_id)
    membership_or_404(db, household_id, user_id)


@router.get(HOUSEHOLDS + "/purchase-suggestions", response_model=PurchaseSuggestionPage)
def suggestions(household_id: UUID, response: Response, product_id: UUID | None = None,
                limit: int = Query(default=30, ge=1, le=50), offset: int = Query(default=0, ge=0),
                db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    procurement_scope(db, household_id, identity.user.id)
    response.headers["Cache-Control"] = "no-store"
    policy = purchase_suggestions.load_policy()
    if product_id is not None:
        ids = [product_id]
    else:
        ids = list(db.scalars(select(Product.id).where(Product.household_id == household_id,
            Product.category.in_(["food", "household"]))
            .order_by(Product.name, Product.id).offset(offset).limit(limit + 1)))
    checked_at = datetime.now(timezone.utc)
    return {"items": [purchase_suggestions.calculate(db, household_id, value, policy=policy, instant=checked_at).data
                      for value in ids[:limit]], "next_offset": offset + limit if len(ids) > limit else None}


def draft_response(db, task):
    response = response_for(db, task)
    draft = db.scalar(select(AIDraft).where(AIDraft.task_id == task.id))
    response["draft"] = {"draft_id": str(draft.id), "revision": draft.revision, "command": draft.command_json}
    return response


def existing_draft(db, identity, home, request_id, fingerprint):
    task = db.scalar(select(AITask).where(AITask.household_id == home, AITask.user_id == identity.user.id,
                                        AITask.request_id == request_id))
    if task is None:
        return None
    if task.request_hash != fingerprint or db.get(PurchaseSuggestionDraft, task.id) is None:
        purchase_suggestions.fail("REQUEST_ID_CONFLICT")
    return draft_response(db, task)


@router.post(HOUSEHOLDS + "/purchase-suggestions/drafts")
def create_draft(household_id: UUID, body: PurchaseDraftRequest, db: Session = Depends(get_db),
                 identity: Identity = Depends(get_identity)):
    procurement_scope(db, household_id, identity.user.id)
    fingerprint = ledger.digest(["v15_purchase", body.model_dump(mode="json")])
    previous = existing_draft(db, identity, household_id, body.request_id, fingerprint)
    if previous is not None:
        return previous
    current = purchase_suggestions.calculate(db, household_id, body.product_id).data
    if current["basis_version"] != body.basis_version:
        purchase_suggestions.fail("PLANNING_BASIS_STALE")
    if current["status"] != "suggested":
        purchase_suggestions.fail("PURCHASE_SUGGESTION_UNAVAILABLE")
    command = {"action": "PLAN_ADD", "name": current["name"], "quantity": current["suggested_quantity"],
               "unit": current["order_unit"]}
    result = {"status": "needs_confirmation", "intent": "SUGGEST_PURCHASE", "quantity_source": "planning_calculation",
              "editable_fields": ["quantity"], "v15_purchase_suggestion": current, "draft": command,
              "reply": assistant_language.text("请核对采购建议后确认。", "Review the purchase suggestion before confirming.")}
    task = AITask(user_id=identity.user.id, household_id=household_id, request_id=body.request_id,
                 request_hash=fingerprint, original_text=current["name"], status="needs_confirmation",
                 household_timezone=planning_facts.business_zone().key, result_json=result,
                 expires_at=datetime.now(timezone.utc) + timedelta(minutes=15), revision=1)
    try:
        db.add(task)
        db.flush()
        db.add_all([PurchaseSuggestionDraft(task_id=task.id, product_id=body.product_id, basis_version=body.basis_version),
                    AIDraft(task_id=task.id, user_id=task.user_id, household_id=household_id,
                            command_json=command, status="pending", revision=1)])
        db.flush()
        response = draft_response(db, task)
        db.commit()
        return response
    except IntegrityError:
        db.rollback()
        membership_or_404(db, household_id, identity.user.id)
        previous = existing_draft(db, identity, household_id, body.request_id, fingerprint)
        if previous is not None:
            return previous
        purchase_suggestions.fail("PURCHASE_DRAFT_CONFLICT")


@router.get("/internal/v1/v15/purchase-suggestion")
def internal_suggestion(item_key: UUID, response: Response, x_user_id: str = Header(),
                        household_id: UUID = Depends(_authorize), db: Session = Depends(get_db)):
    procurement_scope(db, household_id, UUID(x_user_id))
    row = db.execute(select(InventoryItem.version, ProductBatch.product_id).join(ProductBatch)
        .where(InventoryItem.household_id == household_id, InventoryItem.id == item_key,
               InventoryItem.status == "ACTIVE")).first()
    if row is None:
        purchase_suggestions.fail("PRODUCT_FACTS_REQUIRED", 404)
    value = purchase_suggestions.calculate(db, household_id, row.product_id).data
    response.headers["Cache-Control"] = "no-store"
    return {"data": {**value, "item_version": row.version, "snapshot_version": value["basis_version"]}}


def knowledge_object(db, household_id, item_id, user_id):
    membership_or_404(db, household_id, user_id)
    item = db.scalar(select(InventoryItem).where(InventoryItem.id == item_id, InventoryItem.household_id == household_id,
        InventoryItem.status == "ACTIVE").execution_options(populate_existing=True))
    if item is None:
        draft_execution.fail("INVENTORY_NOT_FOUND", 404)
    stored = db.get(InventoryPlanningFacts, item.id, populate_existing=True)
    return item, stored.version if stored else 0


@router.get(HOUSEHOLDS + "/inventory-items/{item_id}/knowledge-evidence", response_model=ItemKnowledge)
async def knowledge(household_id: UUID, item_id: UUID, response: Response,
                    topic: Literal["storage", "opened", "label", "general"] = "general",
                    db: Session = Depends(get_db), identity: Identity = Depends(get_identity)):
    if not v15_flags.enabled("advice", household_id):
        draft_execution.fail("V15_ADVICE_UNAVAILABLE", 404)
    user_id = identity.user.id
    item, facts_version = knowledge_object(db, household_id, item_id, user_id)
    item_version = item.version
    category = {"食品": "food", "food": "food", "日用品": "household", "household": "household"}.get(item.category)
    product_kind = None
    if category == "food" and (item.expires_on or PACKAGED.search(item.name)):
        product_kind = "packaged_food"
    elif category == "household" and CLEANER.search(item.name):
        product_kind = "cleaner"
    checked_at = datetime.now(timezone.utc)
    response.headers["Cache-Control"] = "no-store"
    if category is None:
        evidence = KnowledgeEvidence(status="no_evidence", reason_codes=["CATEGORY_NOT_COVERED"])
    else:
        db.rollback()  # Release the membership lock during the read-only AI call.
        try:
            evidence = KnowledgeEvidence.model_validate(await autonomous.call(identity, household_id,
                "/agent/v15/knowledge", {"category": category, "topic": topic, "locale": assistant_language.current.get(),
                "product_kind": product_kind}, 5))
        except (HTTPException, httpx.HTTPError, ValidationError):
            evidence = KnowledgeEvidence(status="unavailable", reason_codes=["KNOWLEDGE_UNAVAILABLE"])
        latest, version = knowledge_object(db, household_id, item_id, user_id)
        if (latest.version, version) != (item_version, facts_version):
            draft_execution.fail("INVENTORY_VERSION_CONFLICT")
    return ItemKnowledge(object_id=item_id, snapshot_version=ledger.digest([str(item_id), item_version, facts_version]),
                         checked_at=checked_at, knowledge=evidence)
