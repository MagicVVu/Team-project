"""Real gateway, durable job and permission checks; provider is a deterministic fixture."""
import asyncio
import io
import wave
from datetime import timedelta
from uuid import UUID,uuid4
from PIL import Image
from sqlalchemy import select,func
from autonomous_fixtures import execution_state
from test_autonomous import autonomous_ai
from app.dependencies import Identity
from app.models import User
from app.memory_schemas import Message
from test_v09_execution import headers
from app.media_models import Recognition
from app.models import InventoryItem,ShoppingListItem
from app.memory_schemas import RecognitionReference
from app.services import media


def photo(color='red'):
    out=io.BytesIO();Image.new('RGB',(24,24),color).save(out,'JPEG');return out.getvalue()


def configure(state,monkeypatch,tmp_path):
    client,Session,ids=state
    for key in ['P3_PHOTO_ENABLED','P3_VOICE_ENABLED','P3_CLOUD_CONFIGURED']:monkeypatch.setenv(key,'true')
    monkeypatch.setenv('MEDIA_TEMP_DIR',str(tmp_path/'media'))
    monkeypatch.setattr(media,'SessionLocal',Session)
    calls=[]
    async def provider(row,data):
        calls.append(row.id)
        return {'items':[{'name':'苹果','quantity':'5','unit':'个','expiry':'','specification':'','category':'food','source':'cloud_vision','date_candidates':[]}], 'transcript':'','provider_calls':1}
    monkeypatch.setattr(media,'call_provider',provider)
    return '/api/v1/households/'+str(ids['home'])+'/recognitions',calls


def upload(client,route,request_id=None,content=None,**params):
    return client.post(route,headers={**headers(),'Content-Type':'image/jpeg'},params={
        'request_id':request_id or uuid4().hex,'kind':'image','consent':'true',**params},content=content or photo())


def test_release_identity_matches_health_and_capability_contract(execution_state):
    client,_,ids=execution_state
    health=client.get('/api/v1/health',headers=headers()).json()
    capabilities=client.get('/api/v1/agent/execution-capabilities',headers=headers(),params={'household_id':str(ids['home'])}).json()
    assert health['version']=='1.5.4' and health['maintenance_release']=='V1.5-P4'
    assert capabilities['maintenance_release']==capabilities['ai_adapter_release']=='V1.5-P4'
    assert capabilities['protocol_version']=='draft-execution-1' and capabilities['media_protocol']=='recognition-1'


def test_visible_expiry_survives_job_storage_and_public_recovery(execution_state,monkeypatch,tmp_path):
    client,Session,ids=execution_state
    route,_=configure(execution_state,monkeypatch,tmp_path)
    async def provider(row,data):
        return {'items':[{'name':'牛奶','quantity':'1','category':'food','expiry':'2027-03-01',
            'production_date':'2026-12-01','evidence':{'expiry':'EXP 2027-03-01'},'source':'cloud_vision'}]}
    monkeypatch.setattr(media,'call_provider',provider)
    request=uuid4().hex
    assert upload(client,route,request).status_code==202
    result=client.get(route+'/by-request/'+request,headers=headers()).json()
    assert result['status']=='completed'
    item=result['result']['items'][0]
    assert item['expiry']=='2027-03-01' and item['production_date']=='2026-12-01'
    assert item['evidence']['expiry']=='EXP 2027-03-01'
    assert result['inventory_written'] is False and result['shopping_written'] is False


def test_upload_recovery_deduplicates_and_never_writes_inventory(execution_state,monkeypatch,tmp_path):
    client,Session,ids=execution_state;route,calls=configure(execution_state,monkeypatch,tmp_path)
    request=uuid4().hex
    first=upload(client,route,request)
    assert first.status_code==202,first.text
    result=client.get(route+'/by-request/'+request,headers=headers()).json()
    assert result['status']=='completed' and not result['inventory_written']
    assert UUID(result['result']['items'][0]['candidate_id'])
    assert upload(client,route,request).json()['id']==result['id'] and len(calls)==1
    assert upload(client,route,request,photo('blue')).status_code==409
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem))==1
        assert db.scalar(select(func.count()).select_from(ShoppingListItem))==0
    assert not list((tmp_path/'media').glob('*.bin'))


def test_cross_family_missing_consent_invalid_bytes_and_disabled(execution_state,monkeypatch,tmp_path):
    client,_,ids=execution_state;route,calls=configure(execution_state,monkeypatch,tmp_path)
    assert upload(client,route,consent='false').status_code==422
    assert upload(client,route,content=b'not an image').status_code==422
    assert client.post(route,headers={**headers('outsider'),'Content-Type':'image/jpeg'},params={'request_id':'x','kind':'image','consent':'true'},content=photo()).status_code==404
    monkeypatch.setenv('P3_PHOTO_ENABLED','false')
    assert upload(client,route).status_code==503
    assert calls==[]


def test_cancellation_and_expired_worker_do_not_restart_provider(execution_state,monkeypatch,tmp_path):
    client,Session,ids=execution_state;route,calls=configure(execution_state,monkeypatch,tmp_path)
    row=upload(client,route).json()
    current=client.get(route+'/'+row['id'],headers=headers()).json()
    cancelled=client.post(route+'/'+row['id']+'/cancel',headers=headers(),json={'expected_revision':current['revision']})
    assert cancelled.json()['status']=='cancelled'
    assert client.post(route+'/'+row['id']+'/cancel',headers=headers(),json={'expected_revision':1}).json()['status']=='cancelled'
    assert client.get(route+'/'+row['id'],headers=headers('outsider')).status_code==404
    with Session.begin() as db:
        old=db.get(Recognition,UUID(row['id']));old.status='running';old.updated_at=media.now()-timedelta(minutes=5)
    recovered=client.get(route+'/'+row['id'],headers=headers()).json()
    assert recovered['status']=='interrupted' and recovered['can_retry'] and len(calls)==1


def test_failed_provider_keeps_readable_progress_and_cleans_media(execution_state,monkeypatch,tmp_path):
    client,_,_=execution_state;route,calls=configure(execution_state,monkeypatch,tmp_path)
    async def timeout(*args):raise TimeoutError()
    monkeypatch.setattr(media,'call_provider',timeout)
    first=upload(client,route).json()
    result=client.get(route+'/'+first['id'],headers=headers()).json()
    assert result['status']=='failed' and result['can_retry'] and 'MEDIA_' not in result['message']
    assert not list((tmp_path/'media').glob('*.bin'))


def test_audio_validation_and_capabilities(execution_state,monkeypatch,tmp_path):
    client,_,_=execution_state;route,_=configure(execution_state,monkeypatch,tmp_path)
    out=io.BytesIO()
    with wave.open(out,'wb') as audio:
        audio.setnchannels(1);audio.setsampwidth(2);audio.setframerate(16000);audio.writeframes(b'\0\0'*1600)
    result=client.post(route,headers={**headers(),'Content-Type':'audio/wav'},params={'request_id':uuid4().hex,'kind':'audio','consent':True},content=out.getvalue())
    assert result.status_code==202,result.text
    caps=client.get('/api/v1/agent/execution-capabilities',headers=headers()).json()
    assert caps['media_protocol']=='recognition-1' and caps['voice_cloud_transcription']
    monkeypatch.setenv('P3_CLOUD_CONFIGURED','false')
    assert not client.get('/api/v1/agent/execution-capabilities',headers=headers()).json()['photo_cloud_enhancement']


def test_reference_checks_revision_owner_and_real_candidate_ids(execution_state,monkeypatch,tmp_path):
    client,Session,ids=execution_state;route,_=configure(execution_state,monkeypatch,tmp_path)
    first=upload(client,route).json()
    result=client.get(route+'/'+first['id'],headers=headers()).json()
    ref=RecognitionReference(recognition_id=first['id'],revision=result['revision'],candidate_ids=[result['result']['items'][0]['candidate_id']])
    with Session() as db:
        user=db.get(User,ids['user']);identity=Identity(user=user,session_id=uuid4())
        observed=media.observation(db,identity,ids['home'],ref)
        assert observed['authority']=='unverified_observation_not_inventory'
        assert observed['items'][0]['name']=='苹果'
        import pytest
        from fastapi import HTTPException
        with pytest.raises(HTTPException):media.observation(db,identity,ids['home'],ref.model_copy(update={'revision':1}))
        with pytest.raises(HTTPException):media.observation(db,identity,ids['home'],ref.model_copy(update={'candidate_ids':[uuid4()]}))
        with pytest.raises(HTTPException):media.observation(db,Identity(user=db.get(User,ids['outsider']),session_id=uuid4()),ids['home'],ref)


def test_photo_context_reaches_real_manager_and_add_still_requires_confirmation(execution_state,autonomous_ai,monkeypatch,tmp_path):
    from test_session_memory import start,ok,BASE
    from test_work_plans import add
    client,Session,ids=execution_state
    route,_=configure(execution_state,monkeypatch,tmp_path)
    monkeypatch.setenv('P2_DIALOGUE_ENABLED','true')
    first=upload(client,route).json()
    result=client.get(route+'/'+first['id'],headers=headers()).json()
    ref={'recognition_id':first['id'],'revision':result['revision'],'candidate_ids':[result['result']['items'][0]['candidate_id']]}
    head=ok(start(client,ids))
    engine,_=autonomous_ai
    async def image_answer(payload):
        assert payload['media_observation']['authority']=='unverified_observation_not_inventory'
        assert payload['context']['input_source']=='photo'
        assert payload['media_observation']['items'][0]['quantity']=='5'
        return {'action':'resolve','finish_after_resolve':True,'plan':{'speech_act':'question','social_reply':'照片中是5个苹果，还没有登记到库存。'}}
    engine.steps=[image_answer]
    body={'household_id':str(ids['home']),'request_id':uuid4().hex,'conversation_id':head['conversation_id'],
        'conversation_revision':head['conversation_revision'],'text':'看看照片里的苹果','recognition':ref,'input_source':'photo'}
    answered=ok(client.post(BASE+'conversation-turns',headers=headers(),json=body))
    assert '照片中是5个苹果' in answered['reply']
    engine.steps=[add('苹果',2)]
    body.update(request_id=uuid4().hex,conversation_revision=answered['current_conversation_revision'],text='新增2个苹果放厨房')
    response=ok(client.post(BASE+'conversation-turns',headers=headers(),json=body))
    assert response['task']['result']['status']=='needs_confirmation'
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem))==1
        assert db.get(Recognition,UUID(first['id'])).linked_task_id is not None


def test_photo_followup_keeps_observation_without_reupload_and_cancellation_clears_it(execution_state,autonomous_ai,monkeypatch,tmp_path):
    from test_session_memory import start,ok,BASE
    client,Session,ids=execution_state
    route,calls=configure(execution_state,monkeypatch,tmp_path)
    monkeypatch.setenv('P2_DIALOGUE_ENABLED','true')
    first=upload(client,route).json()
    result=client.get(route+'/'+first['id'],headers=headers()).json()
    head=ok(start(client,ids));engine,_=autonomous_ai
    seen=[]
    async def discuss(payload):
        seen.append(payload.get('media_observation'))
        return {'action':'resolve','finish_after_resolve':True,'plan':{'speech_act':'discuss','social_reply':'照片中的苹果还没有入库。'}}
    def turn(text,reference=None):
        nonlocal head
        engine.steps=[discuss]
        body={'household_id':str(ids['home']),'request_id':uuid4().hex,'conversation_id':head['conversation_id'],
              'conversation_revision':head.get('current_conversation_revision',head.get('conversation_revision')),'text':text}
        if reference:body['recognition']=reference
        head=ok(client.post(BASE+'conversation-turns',headers=headers(),json=body))
        return head
    turn('这张照片里是什么',{'recognition_id':first['id'],'revision':result['revision'],'candidate_ids':[result['result']['items'][0]['candidate_id']]})
    turn('刚才照片里的物品呢')
    assert seen[1]['historical'] is True and seen[1]['items'][0]['name']=='苹果'
    assert seen[1]['authority']=='unverified_observation_not_inventory' and len(calls)==1
    assert 'evidence' not in seen[1]['items'][0]
    client.post(route+'/'+first['id']+'/cancel',headers=headers(),json={'expected_revision':result['revision']})
    turn('继续聊聊')
    assert seen[-1] is None
    with Session() as db:
        assert db.scalar(select(func.count()).select_from(InventoryItem))==1


def test_selected_photo_candidates_keep_visible_order_and_reject_duplicate_ids(execution_state,monkeypatch,tmp_path):
    import pytest
    from fastapi import HTTPException
    client,Session,ids=execution_state
    route,_=configure(execution_state,monkeypatch,tmp_path)
    async def two_items(row,data):
        return {'items':[{'name':'Milk'},{'name':'Apple'}],'transcript':''}
    monkeypatch.setattr(media,'call_provider',two_items)
    first=upload(client,route).json()
    result=client.get(route+'/'+first['id'],headers=headers()).json()
    candidates=[x['candidate_id'] for x in result['result']['items']]
    reference=RecognitionReference(recognition_id=first['id'],revision=result['revision'],candidate_ids=list(reversed(candidates)))
    with Session() as db:
        identity=Identity(user=db.get(User,ids['user']),session_id=uuid4())
        observed=media.observation(db,identity,ids['home'],reference)
        assert [x['name'] for x in observed['items']]==['Apple','Milk']
        with pytest.raises(HTTPException):
            media.observation(db,identity,ids['home'],reference.model_copy(update={'candidate_ids':[UUID(candidates[0]),UUID(candidates[0])]}))
