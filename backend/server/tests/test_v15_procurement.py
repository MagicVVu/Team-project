"""Product suggestion basis, isolation and the normal confirmation entry point."""
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta
from uuid import uuid4

import pytest
from sqlalchemy import func, select

from app.models import InventoryItem, ShoppingListItem
from app.services import planning_facts
from test_physical_inventory import PG, add, commit, inventory, products, state
from test_v07_shopping import headers


@pytest.fixture
def prepared(state, tmp_path, monkeypatch):
    client, session, ids = state
    policy = tmp_path / "purchase-policy-test.json"
    policy.write_text('{"version":"synthetic-test-1","reviewed_by":"Test fixture",'
                      '"categories":["food"],"minimum_days_to_label":3}', encoding="utf-8")
    monkeypatch.setenv("V15_PROCUREMENT_POLICY_PATH", str(policy))
    monkeypatch.setenv("V15_PROCUREMENT_ENABLED", "true")
    monkeypatch.setenv("V15_HOUSEHOLD_ALLOWLIST", str(ids['home']))
    today = planning_facts.now().astimezone(planning_facts.business_zone()).date()
    response, _ = add(client, ids, name="Milk", quantity=2, unit="盒", expires_on=str(today + timedelta(days=20)))
    assert response.status_code == 201, response.text
    first_id = response.json()["id"]
    for batch_id in response.json()["inventory_item_ids"]:
        response = client.patch(f"{inventory(ids)}/{batch_id}/planning-facts", headers=headers(), json={
            "operation_id": str(uuid4()), "expected_inventory_version": 1, "expected_facts_version": 0,
            "source": "Synthetic label and count", "preferences": {"minimum_stock": "10", "order_unit": "包", "pack_size": "3"},
            "stock_verification": {"quantity": "1", "unit": "盒"}, "risk_facts": {
                "category": "food", "label_date_type": "use_by", "label_context_valid": True,
                "storage_condition": "refrigerated", "label_storage_condition": "refrigerated", "is_opened": False}})
        assert response.status_code == 200, response.text
    product, = products(client, ids)
    root = f"/api/v1/households/{ids['home']}"
    return client, session, ids, root, product["product_id"], first_id


def get_suggestion(client, root):
    response = client.get(f"{root}/purchase-suggestions", headers=headers())
    assert response.status_code == 200, response.text
    suggestion, = response.json()["items"]
    return suggestion


def make_draft(client, root, suggestion):
    body = {"product_id": suggestion["product_id"], "basis_version": suggestion["basis_version"],
            "request_id": uuid4().hex}
    response = client.post(f"{root}/purchase-suggestions/drafts", headers=headers(), json=body)
    assert response.status_code == 200, response.text
    replay = client.post(f"{root}/purchase-suggestions/drafts", headers=headers(), json=body)
    assert response.json() == replay.json()
    return response.json()["draft_id"]


def test_pack_edit_idempotency_and_stock_entry(prepared):
    client, session, ids, root, product_id, batch_id = prepared
    response = client.post(f"{root}/shopping-list/items", headers=headers(), json={
        "name": "Milk", "quantity": "1", "unit": "盒", "source_inventory_item_id": batch_id})
    assert response.status_code == 201, response.text
    suggestion = get_suggestion(client, root)
    assert (suggestion["product_id"], suggestion["status"], suggestion["stock_quantity"], suggestion["pending_quantity"],
            suggestion["suggested_quantity"], suggestion["order_unit"]) == (product_id, "suggested", "2", "1", "3", "包"), suggestion
    assert client.get(f"{root}/purchase-suggestions", headers=headers("outsider")).status_code == 404
    assert client.get("/api/v1/agent/execution-capabilities", headers=headers(),
                      params={"household_id": ids["home"]}).json()["v15_procurement"]
    draft_id = make_draft(client, root, suggestion)
    info = client.get(f"/api/v1/drafts/{draft_id}/execution", headers=headers()).json()
    assert info["status"] == "pending" and info["editable_fields"] == ["quantity"]
    body = {"operation_id": str(uuid4()), "draft_revision": 1, "task_revision": 1, "edits": {"quantity": "2"}}
    response, _ = commit(client, draft_id, body)
    assert response.status_code == 200, response.text
    receipt = response.json()
    assert receipt["shopping_written"] and not receipt["inventory_written"]
    assert receipt["result"]["purchase_suggestion"]["final_order_quantity"] == "2"
    assert receipt["result"]["purchase_suggestion"]["final_stock_quantity"] == "6"
    shopping_id = receipt["result"]["shopping_item"]["id"]
    assert receipt["result"]["shopping_item"]["source_product_id"] == product_id
    assert commit(client, draft_id, body)[0].json() == receipt
    assert client.get(f"/api/v1/operations/{body['operation_id']}", headers=headers()).json() == receipt
    with session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem)) == 2
        assert db.scalar(select(func.count()).select_from(ShoppingListItem)) == 2
    response = client.post(f"{root}/shopping-list/items/{shopping_id}/purchase", headers=headers(), json={})
    assert response.status_code == 200, response.text
    assert response.json()["created_count"] == 6
    group, = products(client, ids)
    assert group["count"] == 8


def test_pending_unknown_and_stale_basis(prepared):
    client, session, _, root, _, batch_id = prepared
    draft_id = make_draft(client, root, get_suggestion(client, root))
    response = client.post(f"{root}/shopping-list/items", headers=headers(), json={
        "name": "Milk", "quantity": "1", "unit": "盒"})
    assert response.status_code == 201, response.text
    item = response.json()
    assert "PENDING_ASSOCIATION_UNKNOWN" in get_suggestion(client, root)["reason_codes"]
    response, _ = commit(client, draft_id)
    assert response.status_code == 409 and response.json()["detail"]["code"] == "PLANNING_BASIS_STALE"
    response = client.patch(f"{root}/shopping-list/items/{item['id']}", headers=headers(), json={
        "source_inventory_item_id": batch_id, "expected_version": item["version"], "operation_id": str(uuid4())})
    assert response.status_code == 200, response.text
    suggestion = get_suggestion(client, root)
    assert suggestion["status"] == "suggested" and suggestion["pending_quantity"] == "1"
    with session() as db:
        assert db.scalar(select(func.count()).select_from(ShoppingListItem)) == 1


def test_verified_near_label_stock_has_explained_exclusion(prepared):
    from app.services.purchase_suggestions import calculate
    client, session, ids, root, product_id, _ = prepared
    from uuid import UUID
    from app.planning_fact_models import InventoryPlanningFacts
    from app.services import product_grouping

    with session.begin() as db:
        product_grouping.lock_household(db, ids["home"])
        rows = db.scalars(select(InventoryItem).where(InventoryItem.household_id == ids["home"])).all()
        row = rows[0]
        row.expires_on = planning_facts.now().astimezone(planning_facts.business_zone()).date()
        stored = db.get(InventoryPlanningFacts, row.id)
        # Simulate a new authenticated label attestation matching the edited inventory.
        values = dict(stored.facts_json)
        for section in ("risk_facts", "stock_verification"):
            values[section] = {**values[section], "inventory_identity": planning_facts.identity(row, section)}
        stored.facts_json = values
        db.flush()
        current = calculate(db, ids["home"], UUID(product_id)).data
        assert (current["stock_quantity"], current["usable_quantity"], current["status"]) == ("2", "1", "suggested")
        assert current["excluded_item_ids"] == [str(row.id)]
        assert "EXCLUDED_BY_LABEL_WINDOW" in current["reason_codes"]


@pytest.mark.skipif(not PG, reason="Requires isolated PostgreSQL row-lock test database")
def test_two_competing_suggestions_cannot_both_commit(prepared):
    client, _, _, root, _, _ = prepared
    suggestion = get_suggestion(client, root)
    drafts = [make_draft(client, root, suggestion) for _ in range(2)]
    with ThreadPoolExecutor(max_workers=2) as workers:
        responses = list(workers.map(lambda draft: commit(client, draft)[0], drafts))
    assert sorted(item.status_code for item in responses) == [200, 409]
    assert next(item for item in responses if item.status_code == 409).json()["detail"]["code"] == "PLANNING_BASIS_STALE"
