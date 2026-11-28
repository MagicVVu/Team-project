"""Household queries should finish without a model or a fabricated object binding."""
import pytest

from conversation.butler import Overview
from conversation.p85.prose import household_prose
from test_autonomous import Script, req, process
from test_conversation import service, run, SCOPE, NOW


@pytest.mark.parametrize('text,locale', [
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
