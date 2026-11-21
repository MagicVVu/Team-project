from uuid import uuid4

from test_physical_inventory import state
from app.models import InventoryItem
from app.product_models import Product, ProductBatch


def test_group_and_member_matches_share_one_scoped_total(state, monkeypatch):
    client, Session, ids = state
    monkeypatch.setenv("BACKEND_TOOL_TOKEN", "summary-test")
    headers = {"Authorization": "Bearer summary-test", "X-User-ID": str(ids["owner"]),
               "X-Household-ID": str(ids["home"])}
    def read(name):
        response = client.get("/internal/v1/inventory/quantity-summary", params={"name": name}, headers=headers)
        assert response.status_code == 200, response.text
        return response.json()["data"]

    assert read("milk")["total_count"] == 0
    with Session.begin() as db:
        for name, members in [
                ("牛奶", [("早餐饮", "盒", "ACTIVE"), ("牛奶", "盒", "ACTIVE"), ("牛奶", "盒", "FINISHED")]),
                ("低脂牛奶", [("低脂牛奶", "瓶", "ACTIVE")]),
                ("早餐食品", [("草莓牛奶", "瓶", "ACTIVE"), ("面包", "袋", "ACTIVE")]),
                (None, [("牛奶", "盒", "ACTIVE"), ("牛奶", "盒", "DISCARDED")])]:
            group = None
            if name:
                group = Product(id=uuid4(), household_id=ids["home"], name=name, base_unit="盒",
                                category="food", source="test", actor_user_id=ids["owner"])
                db.add(group)
                db.flush()
            for title, unit, status in members:
                row = InventoryItem(id=uuid4(), household_id=ids["home"], name=title, unit=unit, status=status)
                db.add(row)
                db.flush()
                if group:
                    db.add(ProductBatch(product_id=group.id, inventory_item_id=row.id, source="test",
                                        actor_user_id=ids["owner"]))
        db.add(InventoryItem(household_id=ids["other_home"], name="牛奶", unit="盒", status="ACTIVE"))
    for query in ("牛奶", "milk"):
        result = read(query)
        assert result["total_count"] == 5 and result["units"] == {"盒": 3, "瓶": 2}
        assert {(g["name"], g["count"], g["match_scope"]) for g in result["groups"]} == {
            ("牛奶", 2, "whole_group"), ("低脂牛奶", 1, "whole_group"),
            ("早餐食品", 1, "matching_members"), (None, 1, "ungrouped")}
    assert read("纯属缺货")["groups"] == []
    headers["X-Household-ID"] = str(ids["other_home"])
    assert client.get("/internal/v1/inventory/quantity-summary", params={"name":"牛奶"}, headers=headers).status_code == 404
