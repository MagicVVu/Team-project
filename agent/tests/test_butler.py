"""Household queries should finish without a model or a fabricated object binding."""
import pytest

from conversation.butler import Overview
from conversation.quantity_summary import InventorySummary
from conversation.p85.prose import household_prose
from test_autonomous import Script, req, process
from test_conversation import service, run, SCOPE, NOW


def test_inventory_answer_is_brief_but_keeps_each_object_in_the_snapshot():
    value = Overview(scope=SCOPE, checked_at=NOW, total_count=5, expired_count=0, near_count=0,
        missing_date_count=5, low_stock_count=0, pending_count=0, attention=[], shopping=[],
        inventory=[{'id':str(i), 'name':'苹果', 'location':'冰箱' if i == 0 else '储物柜',
                    'label_date':'2027-01-01' if i == 0 else None} for i in range(5)],
        inventory_counts=[{'name':'苹果', 'unit':'个', 'count':5}])
    assert value.reply('overview', False) == '家里有5个苹果。'
    assert '5 items of 苹果' in value.reply('overview', True)
    assert len({row.id for row in value.inventory}) == 5
    assert value.inventory[0].location != value.inventory[1].location
    assert value.inventory[0].label_date != value.inventory[1].label_date
    assert '未登记标签日期' in value.reply('attention', False)


def test_same_unit_summary_hides_group_bookkeeping_but_keeps_product_identity():
    value = InventorySummary(household_id=SCOPE.household_id, query='苹果', checked_at=NOW,
        total_count=5, units={'个':5}, groups=[
            {'product_id':'a', 'name':'红苹果', 'match_scope':'whole_group', 'count':2, 'units':{'个':2}},
            {'product_id':'b', 'name':'青苹果', 'match_scope':'whole_group', 'count':3, 'units':{'个':3}}])
    assert value.reply(False) == '苹果共 5 个。'
    assert len(value.groups) == 2


def test_named_ordinal_after_overview_offers_real_choices_instead_of_guessing():
    from test_session_memory import context
    owner, _, _ = service(multiple=True)
    owner.engine = Script([])
    body = req('第一个牛奶')
    body.context = context(reference_error='SUMMARY_OBJECT_SELECTION_REQUIRED')
    answer = run(process(owner, body, SCOPE))
    assert answer.model_calls == 0
    assert answer.resolved.result['status'] == 'needs_clarification'
    assert {row['id'] for row in answer.resolved.result['candidates']} == {'b1', 'b2'}
    assert 'ACTIVE' not in answer.reply and 'SUMMARY_' not in answer.reply
    assert not answer.inventory_writes and not answer.shopping_writes


@pytest.mark.parametrize('locale', ['zh-CN', 'en'])
def test_object_count_does_not_expose_internal_lifecycle_status(locale):
    owner, _, _ = service()
    owner.engine = Script([{'action':'resolve', 'finish_after_resolve':True, 'plan':{
        'speech_act':'question', 'selector':{'name':'牛奶', 'location':'冰箱'}, 'reads':[{'kind':'quantity'}]}}])
    body = req('核对牛奶在冰箱的登记信息')
    body.context.locale = locale
    answer = run(process(owner, body, SCOPE))
    assert answer.status == 'completed' and 'ACTIVE' not in answer.reply
    assert 'status' not in answer.reply
    assert answer.resolved.result['facts'][0]['status'] == 'ACTIVE'


@pytest.mark.parametrize('text,locale', [
    ('你可以帮我看看我的库存里有什么吗', 'zh-CN'), ('What is in my inventory?', 'en'),
    ('家里有什么库存？', 'zh-CN'), ('今天需要关注什么', 'zh-CN'), ('需要补什么？', 'zh-CN'),
    ('What do we have at home?', 'en'), ('What expires soon?', 'en'), ('What should I buy?', 'en')])
def test_global_queries_do_not_request_an_item(text, locale):
    owner, _, reader = service()
    owner.engine = Script([])
    async def overview(scope):
        assert scope == SCOPE
        return Overview(scope=scope, checked_at=NOW, total_count=2, expired_count=0, near_count=1,
            missing_date_count=1, low_stock_count=0, pending_count=1,
            attention=[{'id': 'a', 'name': 'Milk', 'reason': 'LABEL_DATE_NEAR', 'priority': 1}],
            inventory=[{'id': 'a', 'name': 'Milk'}],
            shopping=[{'id': 'b', 'name': 'Soap', 'quantity': '2', 'unit': '瓶'}])
    reader.household_overview = overview
    body = req(text)
    body.context.locale = locale
    answer = run(process(owner, body, SCOPE))
    assert answer.status == 'completed' and answer.model_calls == 0 and answer.tool_reads == 1
    assert not answer.resolved.reference
    assert answer.resolved.result['household_overview']['total_count'] == 2
    assert 'Soap' in answer.reply if 'buy' in text.lower() or '补' in text else 'Milk' in answer.reply


@pytest.mark.parametrize('text', [
    '可以先打开采购清单，核对一下是否重复，再按类别整理库存。',
    'You can review inventory labels and organize your shopping list by category.',
    '先给常用物品留一个固定位置，整理起来会轻松一些。'])
def test_ordinary_organizing_advice_is_allowed(text):
    assert household_prose(text) == text


@pytest.mark.parametrize('text', ['你家库存里有牛奶。', 'Your inventory contains milk.', '已帮你把牛奶加入采购清单。'])
def test_unverified_fact_or_action_is_rejected(text):
    assert household_prose(text) is None


def test_overview_does_not_end_a_compound_request_before_the_item_read():
    owner, _, reader = service()
    async def overview(scope):
        return Overview(scope=scope, checked_at=NOW, total_count=1, expired_count=0, near_count=0,
            missing_date_count=1, low_stock_count=0, pending_count=0, attention=[],
            inventory=[{'id': 'b1', 'name': '牛奶', 'location': '冰箱'}], shopping=[])
    reader.household_overview = overview
    owner.engine = Script([
        {'action': 'resolve', 'plan': {'speech_act': 'question', 'reads': [{'kind': 'overview'}]}},
        {'action': 'resolve', 'plan': {'speech_act': 'question', 'selector': {'name': '牛奶'},
            'reads': [{'kind': 'location'}]}, 'finish_after_resolve': True}])
    value = run(process(owner, req('帮我看看家里的情况，再查查牛奶在哪里'), SCOPE))
    assert value.status == 'completed' and owner.engine.calls == 2
    assert value.resolved.result['facts'][0]['id'] == 'b1'
    assert any(e.get('kind') == 'household_overview' for e in value.resolved.evidence)
    assert len(value.verified_plans) == 2
