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


@pytest.mark.parametrize('text,selector,items,expected',[
    ('这些已经登记到我家库存了吗？',{},[{'name':'Milk'}],'Milk'),
    ('照片里第二个在库有多少？',{'name':'Milk'},[{'name':'Milk'},{'name':'Apples'}],'Apples'),
    ('How many of this photo item are in stock?',{'name':'Milk'},[{'name':'Milk'}],'Milk')])
def test_photo_candidate_is_only_a_search_term_not_an_inventory_identity(text,selector,items,expected):
    owner,_,reader=service();owner.inventory_model='single-object-1'
    owner.engine=Script([{'action':'resolve','finish_after_resolve':True,'plan':{
        'speech_act':'question','selector':selector,'reads':[{'kind':'quantity'}]}}])
    async def summary(scope,name):
        assert scope==SCOPE and name==expected
        return InventorySummary(household_id=scope.household_id,query=name,checked_at=NOW,total_count=0,units={},groups=[])
    reader.quantity_summary=summary
    observed={'kind':'image','items':items,'authority':'unverified_observation_not_inventory','recognition_id':'synthetic-photo'}
    body=req(text,flexible_dialogue=True).model_copy(update={'context':context().model_copy(update={'media_observation':observed})})
    answer=run(process(owner,body,SCOPE))
    assert answer.status=='completed' and answer.tool_reads==1
    assert answer.resolved.result['inventory_summary']['query']==expected
    assert not answer.resolved.reference and not answer.inventory_writes and not answer.shopping_writes


def test_photo_candidates_cannot_supply_unspoken_write_fields():
    owner,_,reader=service();owner.inventory_model='single-object-1'
    owner.engine=Script([{'action':'resolve','plan':{'speech_act':'request','action':'ADD','write_count':1,
        'fields':{'name':{'value':'Milk','quote':'把这些加入库存'}}}},
        {'action':'ask','clarification':'object'}])
    body=req('把这些加入库存',flexible_dialogue=True).model_copy(update={'context':context().model_copy(update={
        'media_observation':{'kind':'image','items':[{'name':'Milk','quantity':'99'}],'authority':'unverified_observation_not_inventory'}})})
    answer=run(process(owner,body,SCOPE))
    assert answer.status=='needs_input' and not answer.inventory_writes and not answer.shopping_writes
    assert not (answer.resolved and (answer.resolved.result or {}).get('draft'))
