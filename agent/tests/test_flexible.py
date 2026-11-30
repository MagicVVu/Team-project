import pytest
from p0.engines import EngineError
from conversation.flexible import prose, template
from conversation.autonomous.engine import parse
from test_autonomous import execute, req


@pytest.mark.parametrize('value', ['每天花10分钟整理，可以先把3个收纳盒放在厨房。',
    'You can put 2 baskets in the kitchen and label them.', '我今天心情不太好，先聊一会儿也可以。',
    'If you added milk to the list yesterday, review it before buying more.'])
def test_advice_is_not_rejected_for_numbers_locations_or_verbs(value):
    assert prose(value) == value


@pytest.mark.parametrize('value', ['已帮你把牛奶加入了清单。', 'Your inventory contains milk.', '你家现在有5盒牛奶。'])
def test_unsupported_business_claim_is_still_rejected(value):
    assert prose(value) is None


def test_safe_json_normalization_and_no_action_guessing():
    assert parse('```json\n{"decision":{"action":"resolve","plan":{"speech_act":"social","social_reply":"Hello"}}}\n```').plan.speech_act == 'social'
    with pytest.raises(EngineError): parse('{"reply":"moved successfully"}')


def test_free_fact_connections_and_relevant_subset():
    assert template('先看看这里：{{fact:f0}}，也可以先聊聊你的安排。', {'f0':'牛奶位于冰箱。', 'f1':'资料缺失。'}).startswith('先看看这里：牛奶位于冰箱。')
    with pytest.raises(ValueError): template('{{fact:f9}}', {'f0':'Fact'})


def test_format_repair_is_once_and_counted():
    value, engine, _ = execute([EngineError('AUTONOMOUS_DECISION_INVALID'),
        {'action':'resolve','plan':{'speech_act':'discuss','social_reply':'可以先花10分钟整理，再休息一下。'}}], req('怎样轻松整理？', flexible_dialogue=True))
    assert value.status == 'completed' and value.model_calls == 2
    assert 'format_repair' in engine.payloads[1] and '10分钟' in value.reply


def test_confirmation_wording_is_not_a_blanket_refusal():
    value, _, _ = execute([{'action':'resolve','plan':{'speech_act':'discuss','social_reply':'可以先看看预览，确认后才会登记。'}}],
        req('不用确认能不能先看看怎么操作？', flexible_dialogue=True))
    assert value.status == 'completed' and value.error_code is None


def test_work_proposal_is_quoted_and_never_writes():
    value, _, _ = execute([{'action':'decompose','work_plan':{'steps':[{'parts':['新增2个苹果放厨房']},{'parts':['新增1个香蕉放厨房']}]}}],
        req('新增2个苹果放厨房，然后新增1个香蕉放厨房', work_plans_enabled=True, flexible_dialogue=True))
    assert value.work_plan_proposal and value.status == 'completed'
    assert not value.inventory_writes and not value.shopping_writes


def test_repeated_instructions_cannot_silently_drop_the_second_item():
    value, _, _ = execute([{'action':'resolve','plan':{'speech_act':'request','action':'ADD','write_count':1}}],
        req('新增1瓶水放厨房，同时新增1个杯子放柜子', work_plans_enabled=True, flexible_dialogue=True))
    assert len(value.work_plan_proposal.steps) == 2 and value.resolved.result is None


def test_empty_completion_of_an_ordinary_question_can_recover_once():
    value, engine, _ = execute([{'action':'finish'}, {'action':'resolve', 'plan':{'speech_act':'discuss',
        'social_reply':'可以先花10分钟收拾桌面，再决定是否继续。'}}], req('给我一个10分钟整理计划', flexible_dialogue=True))
    assert value.status == 'completed' and engine.calls == 2 and value.metrics['empty_completion_repairs'] == 1


def test_empty_completion_repair_does_not_loop():
    value, engine, _ = execute([{'action':'finish'}, {'action':'finish'}], req('解释先入先出', flexible_dialogue=True))
    assert value.status == 'needs_input' and engine.calls == 2


def test_shared_action_and_trusted_reference_do_not_require_rephrasing():
    from conversation.flexible import explicit_steps
    from test_conversation import reference
    from test_session_memory import context
    values = explicit_steps('Record 1 bottle of water in the kitchen and 1 cup in the cupboard.', allow_shared=True)
    assert values[1]['parts'] == ['Record', '1 cup in the cupboard.']
    body = req('核对它的位置和日期', flexible_dialogue=True)
    body.context = context(reference=reference())
    value, engine, _ = execute([], body, known_dates=True)
    assert value.status == 'completed' and engine.calls == 0
