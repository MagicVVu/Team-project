from uuid import uuid4
from sqlalchemy import select, func
from test_autonomous import autonomous_ai, execution_state
from test_session_memory import start, send, ok, BASE
from test_v09_execution import headers
from app.models import InventoryItem


def add(name, count):
    return {'action':'resolve','finish_after_resolve':True,'plan':{'speech_act':'request','action':'ADD','write_count':1,'fields':{
        'name':{'value':name,'quote':name},'quantity':{'value':str(count),'quote':str(count)+'个'},
        'unit':{'value':'个','quote':str(count)+'个'},'location':{'value':'厨房','quote':'厨房'}}}}


def setup_plan(state, fixture, monkeypatch):
    client, _, ids = state
    engine, _ = fixture
    for key in ['P2_WORK_PLANS_ENABLED','P2_DIALOGUE_ENABLED','P2_INLINE_CONFIRMATION_ENABLED']:
        monkeypatch.setenv(key, 'true')
    # A model may return reversed steps; the backend must preserve source order.
    engine.steps = [{'action':'decompose','work_plan':{'steps':[{'parts':['新增1个香蕉放厨房']},{'parts':['新增2个苹果放厨房']}]}}]
    session = ok(start(client, ids))
    body = {'household_id':str(ids['home']), 'request_id':uuid4().hex,'conversation_id':session['conversation_id'],
        'conversation_revision':session['conversation_revision'],'text':'新增2个苹果放厨房，然后新增1个香蕉放厨房',
        'client_capabilities':['work_plan_v1']}
    response = ok(client.post(BASE+'conversation-turns', headers=headers(), json=body))
    return response['work_plan'], body


def control(client, ids, plan, action='continue', request_id=None):
    path = f"/api/v1/agent/work-plans/{plan['id']}/" + (f"steps/{plan['current_step_id']}/skip" if action == 'skip' else action)
    body = {'household_id':str(ids['home']), 'request_id':request_id or uuid4().hex,'expected_revision':plan['revision']}
    return client.post(path, headers=headers(), json=body), path, body


def commit(client, result):
    task = result['response']['task']
    execution = ok(client.get('/api/v1/drafts/'+task['draft_id']+'/execution', headers=headers()))
    return client.post('/api/v1/drafts/'+task['draft_id']+'/commit', headers=headers(), json={
        'operation_id':str(uuid4()),'draft_revision':execution['draft_revision'],'task_revision':execution['task_revision'],'edits':{}})


def test_two_steps_require_two_confirmations_and_replay_without_models(execution_state, autonomous_ai, monkeypatch):
    client, Session, ids = execution_state
    engine, _ = autonomous_ai
    plan, parent = setup_plan(execution_state, autonomous_ai, monkeypatch)
    assert len(plan['steps']) == 2 and not any(row['task_id'] for row in plan['steps'])
    assert [row['text'] for row in plan['steps']] == ['新增2个苹果放厨房', '新增1个香蕉放厨房']
    engine.steps = [add('苹果', 2)]
    response, path, body = control(client, ids, plan)
    first = ok(response)
    assert first['work_plan']['steps'][0]['status'] == 'awaiting_confirmation'
    reads = engine.calls
    assert ok(client.post(path, headers=headers(), json=body))['response']['request_id'] == body['request_id']
    assert engine.calls == reads
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem)) == 1
    task = first['response']['task']
    state = ok(client.get('/api/v1/drafts/'+task['draft_id']+'/execution', headers=headers()))
    preview = ok(client.post('/api/v1/drafts/'+task['draft_id']+'/execution-preview', headers=headers(), json={
        'task_revision':state['task_revision'],'draft_revision':state['draft_revision'],'edits':{}}))
    assert preview['created_count'] == 2 and preview['prospective'] and not preview['inventory_written']
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem)) == 1
    assert commit(client, first).status_code == 200
    plan = ok(client.get('/api/v1/agent/work-plans/'+plan['id'], headers=headers(), params={'household_id':str(ids['home'])}))
    assert plan['steps'][0]['status'] == 'completed' and plan['steps'][1]['status'] == 'queued'
    engine.steps = [add('香蕉', 1)]
    second = ok(control(client, ids, plan)[0])
    assert second['work_plan']['steps'][1]['status'] == 'awaiting_confirmation'
    assert commit(client, second).status_code == 200
    latest = ok(client.get(BASE+'conversation', headers=headers(), params={'household_id':str(ids['home'])}))
    assert latest['work_plan']['status'] == 'completed'
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem)) == 4


def test_scope_skip_stop_and_old_client_compatibility(execution_state, autonomous_ai, monkeypatch):
    client, _, ids = execution_state
    plan, _ = setup_plan(execution_state, autonomous_ai, monkeypatch)
    route = '/api/v1/agent/work-plans/'+plan['id']
    assert client.get(route, headers=headers('outsider'), params={'household_id':str(ids['home'])}).status_code == 404
    skipped = ok(control(client, ids, plan, 'skip')[0])['work_plan']
    assert skipped['steps'][0]['status'] == 'skipped'
    stopped = ok(control(client, ids, skipped, 'stop')[0])['work_plan']
    assert stopped['status'] == 'cancelled'
    assert control(client, ids, stopped)[0].status_code == 409


def test_skip_cancels_current_draft_and_stops_old_confirmation(execution_state, autonomous_ai, monkeypatch):
    client, _, ids = execution_state
    engine, _ = autonomous_ai
    plan, _ = setup_plan(execution_state, autonomous_ai, monkeypatch)
    engine.steps = [add('苹果', 2)]
    first = ok(control(client, ids, plan)[0])
    after = ok(control(client, ids, first['work_plan'], 'skip')[0])
    assert after['work_plan']['steps'][0]['status'] == 'skipped'
    assert commit(client, first).status_code == 409


def test_explicit_chat_stop_and_failed_turn_can_be_continued(execution_state, autonomous_ai, monkeypatch):
    from p0.engines import EngineError
    client, _, ids = execution_state
    engine, _ = autonomous_ai
    plan, _ = setup_plan(execution_state, autonomous_ai, monkeypatch)
    engine.steps = [EngineError('MODEL_TIMEOUT')]
    first = ok(control(client, ids, plan)[0])
    assert first['response']['dialogue']['status'] == 'stopped'
    engine.steps = [add('苹果', 2)]
    second = ok(control(client, ids, first['work_plan'])[0])
    assert second['work_plan']['steps'][0]['status'] == 'awaiting_confirmation'
    engine.steps = [{'action':'work_control','work_control':'stop'}]
    body = {'household_id':str(ids['home']), 'request_id':uuid4().hex,
        'conversation_id':second['response']['conversation_id'],
        'conversation_revision':second['response']['current_conversation_revision'],
        'text':'停止这组任务','client_capabilities':['work_plan_v1']}
    stopped = ok(client.post(BASE+'conversation-turns', headers=headers(), json=body))
    assert stopped['work_plan']['status'] == 'cancelled'
    assert '已停止' in stopped['reply']


def test_concurrent_continuations_create_only_one_task(execution_state, autonomous_ai, monkeypatch):
    import asyncio
    from concurrent.futures import ThreadPoolExecutor
    import pytest
    from test_physical_inventory import PG
    if not PG:
        pytest.skip('Real row locking requires the isolated PostgreSQL run')
    client, _, ids = execution_state
    engine, _ = autonomous_ai
    plan, _ = setup_plan(execution_state, autonomous_ai, monkeypatch)
    async def slow(payload):
        await asyncio.sleep(.2)
        return add('苹果', 2)
    engine.steps = [slow]
    with ThreadPoolExecutor(2) as pool:
        codes = list(pool.map(lambda _: control(client, ids, plan)[0].status_code, range(2)))
    assert sorted(codes) == [200, 409]
    assert engine.calls == 2
