from copy import deepcopy
from decimal import Decimal
import pytest

from conversation.presentation import object_lines, calculation_lines, reason_text, status_text
from conversation.butler import Overview
from conversation.v15.advice import lines as advice_lines
from conversation.v15.schemas import Advice, Risk, Forecast
from test_autonomous import Script, req, process
from test_conversation import service, run, SCOPE, NOW


def apples():
    return [dict(id=str(i), name='苹果', unit='个', quantity='1', status='ACTIVE',
        location='冰箱' if i < 2 else '储物柜', opened_at=None, label_expiry='2027-01-01') for i in range(5)]


@pytest.mark.parametrize('english', [False, True])
def test_locations_group_only_equal_display_values(english):
    rows = apples(); before = deepcopy(rows)
    text = '\n'.join(object_lines(rows, {'location'}, english))
    assert len(text.splitlines()) == 2 and '2' in text and '3' in text
    assert '冰箱' in text and '储物柜' in text and 'ACTIVE' not in text
    assert rows == before and len({row['id'] for row in rows}) == 5


@pytest.mark.parametrize('english', [False, True])
def test_dates_keep_distinctions_and_do_not_infer_unopened(english):
    rows = apples();rows[0]['label_expiry'] = '2027-02-01'
    text = '\n'.join(object_lines(rows, {'dates'}, english))
    assert len(text.splitlines()) == 2 and '2027-01-01' in text and '2027-02-01' in text
    assert 'unopened' not in text and '未开封' not in text
    assert 'not recorded' in text if english else '还没登记开封日期' in text


@pytest.mark.parametrize('english', [False, True])
def test_many_distinct_dates_default_to_range_with_details_available(english):
    rows = apples()
    for i, row in enumerate(rows):
        row['label_expiry'] = f'2027-01-{i+1:02}'
    text = '\n'.join(object_lines(rows, {'dates'}, english, {'label_expiry'}))
    assert len(text.splitlines()) == 1 and '2027-01-01' in text and '2027-01-05' in text
    assert 'opened' not in text and '开封' not in text
    assert len(object_lines(rows, {'dates'}, english, {'label_expiry'}, detailed=True)) == 5


def test_grouped_marker_is_shared_by_risk_and_legacy_reads():
    from conversation.schemas import AgentResult
    from test_conversation import service
    owner, _, reader = service(multiple=True)
    rows = [b for item in reader.data.items for b in item.batches]
    result = AgentResult(status='answered', intent='QUERY_INVENTORY', original_text='库存', reply='汇总', trace_id='test', facts=rows)
    assert result.grouped_read
    owner.engine = Script([{'action':'resolve','finish_after_resolve':True,
        'plan':{'speech_act':'question','selector':{'name':'牛奶'},'reads':[{'kind':'risk'}]}}])
    answer = run(process(owner, req('牛奶的风险如何'), SCOPE))
    assert answer.resolved.result['grouped_read']
    assert len(answer.resolved.result['facts']) == 2


@pytest.mark.parametrize('english', [False, True])
def test_quantities_keep_mixed_units_separate(english):
    rows = apples();rows[0]['unit'] = '盒'
    text = '\n'.join(object_lines(rows, {'quantity'}, english))
    assert len(text.splitlines()) == 2 and '4' in text and '1' in text
    assert object_lines(rows, {'risk'}, english) == []


@pytest.mark.parametrize('state', ['insufficient_data', 'needs_review', 'excluded', 'unavailable', 'NEW_PRIVATE_STATUS'])
@pytest.mark.parametrize('english', [False, True])
def test_planning_metadata_never_leaks_protocol_fields(state, english):
    value = {'forecast': [{'item_key':'private-object-id', 'status':state, 'remaining_days':None,
        'reason_codes':['FEWER_THAN_14_COMPLETE_DAYS', 'SOME_NEW_INTERNAL_CODE', 'SOME_NEW_INTERNAL_CODE']}]}
    text = '\n'.join(calculation_lines(value, english))
    assert 'SOME_NEW_INTERNAL_CODE' not in text and 'private-object-id' not in text
    if '_' in state or state.isupper():
        assert state not in text
    assert 'remaining_days' not in text and '14' in text
    assert '部分依据还需核对' in text if not english else 'Some supporting evidence' in text


@pytest.mark.parametrize('english', [False, True])
def test_incomplete_consumption_is_not_presented_as_complete(english):
    text = '\n'.join(calculation_lines({'consumption_summary':[{
        'name':'牛奶', 'status':'insufficient_data', 'effective_quantity':'0', 'unit':'盒',
        'reason_codes':['RECORDING_COMPLETENESS_UNKNOWN']}]}, english))
    assert '0' in text and ('未登记的消耗' in text if not english else 'Unrecorded consumption' in text)
    assert 'insufficient_data' not in text


@pytest.mark.parametrize('text', ['牛奶在哪里', '牛奶什么时候到期', '牛奶什么时候过期'])
def test_broad_read_answers_without_forcing_an_individual_choice(text):
    owner, _, reader = service(multiple=True)
    owner.engine = Script([])
    answer = run(process(owner, req(text), SCOPE))
    assert answer.status == 'completed' and answer.model_calls == 0
    assert answer.resolved.result['status'] == 'answered' and answer.resolved.result['grouped_read']
    assert len(answer.resolved.result['facts']) == 2
    if '到期' in text or '过期' in text:
        assert '开封' not in answer.reply and '标签日期' in answer.reply
    assert not answer.inventory_writes and not answer.resolved.reference


def test_full_shopping_totals_merge_display_without_changing_entries():
    value = Overview(scope=SCOPE, checked_at=NOW, total_count=0, expired_count=0, near_count=0,
        missing_date_count=0, low_stock_count=0, pending_count=6, attention=[], inventory=[],
        shopping=[dict(id=str(i), name='苹果', quantity='1', unit='个') for i in range(5)],
        shopping_counts=[dict(name='苹果', quantity='6', unit='个', entries=6)])
    assert value.reply('shopping', False) == '待购有苹果6个。'
    assert len(value.shopping) == 5
    value.shopping_counts = []
    assert '另有1项' in value.reply('shopping', False)


def test_new_status_and_reason_fallbacks_are_readable():
    assert 'NEW_STATUS' not in status_text('NEW_STATUS')
    assert 'NEW_REASON' not in reason_text('NEW_REASON', True)


@pytest.mark.parametrize('english', [False, True])
def test_zero_stock_forecast_is_not_mislabeled_as_missing_consumption(english):
    advice = Advice(object_id='private-id', snapshot_version='v1', checked_at=NOW,
        risk=Risk(status='available', reason_codes=[], forecast=Forecast(status='current_zero')))
    text = '\n'.join(advice_lines(advice, english))
    assert 'zero' in text if english else '为零' in text
    assert 'private-id' not in text and 'current_zero' not in text
