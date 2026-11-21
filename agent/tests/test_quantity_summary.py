import pytest
from p0.domain import DomainError
from conversation.quantity_summary import InventorySummary
from test_autonomous import Script, req, process
from test_conversation import service, run, SCOPE, NOW, reference
from test_session_memory import context


@pytest.mark.parametrize("query,name,locale", [
    ("牛奶还剩多少", "牛奶", "zh-CN"), ("家里还有几盒牛奶", "牛奶", "zh-CN"),
    ("How much milk do we have left?", "milk", "en")])
def test_named_stock_query_finishes_with_current_grouped_count(query, name, locale):
    owner, _, reader = service()
    owner.inventory_model = "single-object-1"
    owner.engine = Script([])
    async def summary(scope, query_name):
        assert scope == SCOPE and query_name == name
        return InventorySummary(household_id=scope.household_id, query=name, checked_at=NOW,
            total_count=3, units={"盒":2, "瓶":1}, groups=[
                dict(product_id="a", name="纯牛奶", match_scope="whole_group", count=2, units={"盒":2}),
                dict(product_id="b", name="低脂牛奶", match_scope="whole_group", count=1, units={"瓶":1})])
    reader.quantity_summary = summary
    body = req(query).model_copy(update={"context":context(reference=reference()).model_copy(update={"locale":locale})})
    answer = run(process(owner, body, SCOPE))
    assert (answer.status, answer.model_calls, answer.tool_reads) == ("completed", 0, 1)
    assert answer.resolved.result["inventory_summary"]["total_count"] == 3
    assert not answer.resolved.reference and answer.resolved.preserve_active
    assert "低脂牛奶" in answer.reply and ("3 items" if locale == "en" else "3 件") in answer.reply

    async def fail(scope, name):
        raise DomainError("TOOL_UNAVAILABLE", "暂时无法核实库存。", 503)
    reader.quantity_summary = fail
    unavailable = run(process(owner, body, SCOPE))
    assert unavailable.stop_reason == "data_unavailable" and unavailable.error_code == "TOOL_UNAVAILABLE"
