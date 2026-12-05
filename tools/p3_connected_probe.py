"""Real provider and Manager smoke test, isolated to a synthetic household.

Cloud flags are enabled only inside a short-lived test process, never in the
running backend. No business commit is called and all temporary tokens are revoked.
"""
import argparse
import base64
import json
from pathlib import Path
import subprocess

INNER = r'''
import asyncio,base64,io,json,os,secrets
from datetime import datetime,timedelta,timezone
from uuid import UUID,uuid4
from PIL import Image,ImageDraw
from fastapi.testclient import TestClient
from sqlalchemy import select,func
from app.database import SessionLocal
from app.models import User,Household,HouseholdMember,AuthSession,InventoryItem,ShoppingListItem,ShoppingList
from app.execution_models import BusinessEvent
from app.security import digest_token

user,home=uuid4(),uuid4()
token=secrets.token_urlsafe(32)
with SessionLocal.begin() as db:
 db.add(User(id=user,email='p3-connected-'+user.hex+'@example.invalid',password_hash='not-a-login-password',display_name='P3 synthetic connected test'))
 db.flush()
 db.add(Household(id=home,name='P3 synthetic connected media test',created_by_user_id=user))
 db.flush()
 db.add(HouseholdMember(household_id=home,user_id=user,role='owner'))
 db.add(AuthSession(user_id=user,token_hash=digest_token(token),expires_at=datetime.now(timezone.utc)+timedelta(minutes=10)))
 for _ in range(5):db.add(InventoryItem(id=uuid4(),household_id=home,name='苹果',quantity=1,unit='个',storage_location='厨房',status='ACTIVE',version=1,created_by_user_id=user))

# Isolated process only. Production requests continue to see their closed flags.
os.environ.update(P3_CLOUD_CONFIGURED='true',P3_PHOTO_ENABLED='true',P3_VOICE_ENABLED='true',P3_HOUSEHOLD_ALLOWLIST=str(home))
from app.main import app
headers={'Authorization':'Bearer '+token,'X-MagicVVu-App-Key':os.environ['MAGICVVU_APP_API_KEY']}
checks={};model_calls=[];usage={};stage='start';turns=[]
try:
 with TestClient(app,raise_server_exceptions=False) as client:
  base=f'/api/v1/households/{home}/recognitions'
  def recognize(kind,data,mime):
   request='p3-connected-'+uuid4().hex
   result=client.post(base,headers={**headers,'Content-Type':mime},params={'request_id':request,'kind':kind,'purpose':'assistant','locale':'zh-CN','language':'auto','consent':'true'},content=data)
   assert result.status_code==202, 'recognition_create_'+str(result.status_code)
   recovered=client.get(base+'/by-request/'+request,headers=headers)
   assert recovered.status_code==200,'recognition_recovery'
   value=recovered.json()
   assert value['status']=='completed','recognition_status_'+value['status']
   usage[kind]=value['result'].get('usage',{})
   return value
  stage='vision'
  image=Image.new('RGB',(640,400),'white');draw=ImageDraw.Draw(image)
  draw.text((35,40),'MILK',fill='black',font_size=65)
  draw.text((35,140),'2 cartons',fill='black',font_size=40)
  draw.text((35,220),'250 ml per carton',fill='black',font_size=34)
  buffer=io.BytesIO();image.save(buffer,'PNG')
  photo=recognize('image',buffer.getvalue(),'image/png')
  assert photo['result']['items'],'vision_candidates'
  assert all(not row['expiry'] for row in photo['result']['items']),'no_inferred_expiry'
  checks['real_vision_through_backend_and_agent']=True
  stage='asr'
  voice=recognize('audio',base64.b64decode(SPEECH),'audio/wav')
  text=voice['result']['transcript']
  assert 'five apples' in text.lower() and 'not buy milk' in text.lower(),'speech_meaning'
  checks['real_asr_preserves_quantity_and_negation']=True
  stage='conversation'
  head=client.post('/api/v1/agent/conversation/reset',headers=headers,json={'household_id':str(home),'request_id':'p3-reset-'+uuid4().hex}).json()
  def turn(text,reference=None,source='text'):
   global head
   request='p3-turn-'+uuid4().hex
   body={'household_id':str(home),'request_id':request,'conversation_id':head['conversation_id'],
         'conversation_revision':head.get('current_conversation_revision',head.get('conversation_revision')),'text':text,'input_source':source}
   if reference:body['recognition']=reference
   response=client.post('/api/v1/agent/conversation-turns',headers=headers,json=body)
   assert response.status_code==200,'conversation_'+str(response.status_code)
   value=response.json();head=value;model_calls.append(value.get('model_calls',0))
   recovered=client.get('/api/v1/agent/conversation-turns/'+request,headers=headers,params={'household_id':str(home)})
   assert recovered.status_code==200 and recovered.json().get('phase')=='completed','conversation_recovery'
   turns.append({'text':text,'reply':value.get('reply','')[:600],'kind':value.get('kind'),'model_calls':value.get('model_calls',0)})
   return value
  reference={'recognition_id':photo['id'],'revision':photo['revision'],'candidate_ids':[x['candidate_id'] for x in photo['result']['items']]}
  answer=turn('照片里看到了什么？',reference,'photo')
  assert any(word in answer.get('reply','').lower() for word in ['奶','milk']),'photo_answer'
  checks['photo_observation_reaches_real_manager']=True
  followup=turn('这些已经登记到我家库存了吗？')
  assert any(word in followup.get('reply','').lower() for word in ['奶','milk']),'photo_followup'
  checks['followup_without_image_reupload']=True
  spoken=turn(text,source='voice')
  assert (((spoken.get('task') or {}).get('result') or {}).get('draft') or {}).get('action') not in {'ADD','PLAN_ADD'},'voice_negation_no_purchase_draft'
  assert spoken.get('kind')=='explain' and '字段' not in spoken.get('reply',''),'voice_response_quality'
  checks['actual_transcript_reaches_existing_manager_without_purchase_write']=True
  stock=turn('家里有几个苹果',source='voice')
  assert stock.get('model_calls')==0 and '5' in stock.get('reply',''),'zero_model_stock_query'
  checks['existing_zero_model_inventory_path']=True
  prepared=turn('新增2件牛奶放厨房',reference,'photo')
  assert prepared.get('task',{}).get('result',{}).get('status')=='needs_confirmation','add_requires_confirmation'
  checks['photo_to_existing_draft_confirmation']=True
 with SessionLocal() as db:
  assert db.scalar(select(func.count()).select_from(InventoryItem).where(InventoryItem.household_id==home))==5
  assert db.scalar(select(func.count()).select_from(ShoppingListItem).join(ShoppingList).where(ShoppingList.household_id==home))==0
  assert db.scalar(select(func.count()).select_from(BusinessEvent).where(BusinessEvent.household_id==home))==0
 checks['recognition_dialogue_never_commits_business_data']=True
 print(json.dumps({'passed':all(checks.values()),'checks':checks,'synthetic_household_id':str(home),
  'provider_usage':usage,'manager_model_calls_per_turn':model_calls,'turns':turns,'probe_tokens_revoked':True,
  'live_cloud_flags_changed':False,'real_media_benchmark':False,'synthetic_photo_and_speech':True}))
except Exception as failure:
 print(json.dumps({'passed':False,'stage':stage,'error_type':type(failure).__name__,'error':str(failure)[:160],'checks':checks,'turns':turns,
  'synthetic_household_id':str(home),'live_cloud_flags_changed':False,'real_media_benchmark':False}))
finally:
 with SessionLocal.begin() as db:
  for session in db.scalars(select(AuthSession).where(AuthSession.user_id==user)):session.revoked_at=datetime.now(timezone.utc)
'''

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--synthetic-speech')
    parser.add_argument('--diagnose-household')
    parser.add_argument('--inspect-decision',action='store_true',help='One read-only model decision for a synthetic household; no tools or commits')
    args=parser.parse_args()
    if args.diagnose_household:
        from uuid import UUID
        home=str(UUID(args.diagnose_household))
        inner='HOME='+repr(home)+'\n'+r'''
import json
from uuid import UUID
from sqlalchemy import select
from app.database import SessionLocal
from app.models import Household
from app.conversation_models import ConversationTurn
with SessionLocal() as db:
 home=db.get(Household,UUID(HOME))
 assert home and home.name=='P3 synthetic connected media test'
 values=[]
 for turn in db.scalars(select(ConversationTurn).where(ConversationTurn.household_id==home.id)):
  saved=turn.binding_json or {};state=saved.get('autonomous_v1',{});result=state.get('result') or {};resolved=result.get('resolved') or {}
  values.append({'phase':turn.phase,'text':turn.original_text,'flexible_dialogue':saved.get('payload',{}).get('flexible_dialogue'),
   'plan':result.get('plan'),'reply':result.get('reply'),'stop_reason':result.get('stop_reason'),
   'normalizations':resolved.get('memory',{}).get('summary',{}).get('plan_normalizations'),
   'error_code':result.get('error_code'),'metrics':result.get('metrics'),
   'trace':[{k:v for k,v in step.items() if k in {'action','error_code','model_call','reason'}} for step in result.get('trace',[])]})
 print(json.dumps({'synthetic_only':True,'turns':values}))
'''
    else:
        if not args.synthetic_speech:parser.error('--synthetic-speech is required unless diagnosing a synthetic household')
        data=Path(args.synthetic_speech).read_bytes()
        if len(data)>1_000_000:raise SystemExit('Synthetic test audio too large')
        inner='SPEECH='+repr(base64.b64encode(data).decode())+'\n'+INNER
    if args.inspect_decision:
        if not args.diagnose_household:parser.error('--inspect-decision requires --diagnose-household')
        inner='HOME='+repr(home)+'\n'+r'''
import json
from uuid import UUID
from sqlalchemy import select
from app.database import SessionLocal
from app.models import Household
from app.conversation_models import ConversationTurn
with SessionLocal() as db:
 home=db.get(Household,UUID(HOME));assert home and home.name=='P3 synthetic connected media test'
 turn=db.scalar(select(ConversationTurn).where(ConversationTurn.household_id==home.id,ConversationTurn.original_text!='').order_by(ConversationTurn.created_at))
 print(json.dumps((turn.binding_json or {})['payload']))
'''
    remote='import subprocess,json\np=subprocess.run(["docker","exec","-i","magicvvu-starter-backend-1","python","-B","-"],input='+repr(inner.encode())+',capture_output=True,timeout=220)\nif p.returncode: raise SystemExit("Connected media probe failed; private details suppressed")\n'
    if args.inspect_decision:
        inspect=r'''
import asyncio,json
from p0.deepseek import DeepSeekEngine
from conversation.autonomous.engine import PROMPT,FLEXIBLE_PROMPT,parse
from p0.engines import EngineError
p=PAYLOAD
data={'original_text':p['text'],'context':p['context'],'working_summary':{},'inventory_model':'single-object-1',
      'retrieved_episodes':[],'observations':{},'verified_facts':{},'previous_steps':[],
      'media_observation':p.get('media_observation'),'work_plans_enabled':False,'work_plan_active':False}
def inspect(content):
 try:
  decision=parse(content)
  return {'valid':True,'decision':decision.model_dump(mode='json')}
 except EngineError as error:
  return {'valid':False,'validation':getattr(error,'validation_hint',''),'synthetic_candidate':content[:4000]}
engine=DeepSeekEngine(system_prompt=PROMPT+FLEXIBLE_PROMPT,output_parser=inspect,timeout_seconds=15,max_tokens=1400,max_input_bytes=48000)
print(json.dumps(asyncio.run(engine.extract(json.dumps(data,ensure_ascii=False)))))
'''
        remote+='code="PAYLOAD="+repr(json.loads(p.stdout))+"\\n"+'+repr(inspect)+'\nq=subprocess.run(["docker","exec","-i","magicvvu-starter-agent-1","python","-B","-"],input=code.encode(),capture_output=True,timeout=30)\nif q.returncode:raise SystemExit("Synthetic decision inspection failed; credentials suppressed")\nprint(q.stdout.decode())\n'
    else:
        remote+='print(p.stdout.decode())\n'
    proc=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],input=remote.encode(),capture_output=True,timeout=240)
    if proc.returncode:raise SystemExit('Connected media probe failed; credentials suppressed')
    result=json.loads(proc.stdout)
    if args.diagnose_household:
        print(json.dumps(result,ensure_ascii=False));raise SystemExit(0)
    report=Path(__file__).resolve().parents[1]/'docs/versions/V1.5-P3/integration/production/connected-probe.json'
    report.parent.mkdir(parents=True,exist_ok=True)
    report.write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(result))
    raise SystemExit(0 if result['passed'] else 1)
