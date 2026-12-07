"""Production HTTP checks use a newly isolated synthetic household, never real stock."""
import json,subprocess
from pathlib import Path

INNER=r'''
import json,os,secrets
from datetime import datetime,timedelta,timezone
from uuid import uuid4
from sqlalchemy import select,func
import httpx
from app.database import SessionLocal
from app.models import User,Household,HouseholdMember,AuthSession,InventoryItem
from app.media_models import Recognition
from app.security import digest_token
from app.execution_models import BusinessEvent

user,outsider,home,foreign_home=[uuid4() for _ in range(4)]
tokens=[secrets.token_urlsafe(32),secrets.token_urlsafe(32)]
candidate,recognition=uuid4(),uuid4()
with SessionLocal.begin() as db:
 for uid,name in [(user,'P3 recognition acceptance'),(outsider,'P3 isolation acceptance')]:
  db.add(User(id=uid,email='p3-media-'+uid.hex+'@example.invalid',password_hash='not-a-login-password',display_name=name))
 db.flush()
 for hid,uid in [(home,user),(foreign_home,outsider)]:
  db.add(Household(id=hid,name='P3 synthetic recognition acceptance',created_by_user_id=uid))
 db.flush()
 for hid,uid,token in [(home,user,tokens[0]),(foreign_home,outsider,tokens[1])]:
  db.add(HouseholdMember(household_id=hid,user_id=uid,role='owner'))
  db.add(AuthSession(user_id=uid,token_hash=digest_token(token),expires_at=datetime.now(timezone.utc)+timedelta(minutes=10)))
 for _ in range(5):db.add(InventoryItem(id=uuid4(),household_id=home,name='苹果',quantity=1,unit='个',storage_location='储物柜',status='ACTIVE',version=1,created_by_user_id=user))
 db.add(Recognition(id=recognition,user_id=user,household_id=home,request_id='p3-synthetic-'+uuid4().hex,fingerprint='0'*64,
   kind='image',purpose='assistant',locale='zh-CN',language='auto',mime='image/jpeg',status='completed',revision=2,
   result_json={'items':[{'candidate_id':str(candidate),'name':'苹果','quantity':'5','unit':'个','expiry':'','source':'cloud_vision','category':'food'}],
     'transcript':'','provider_calls':0,'model':'synthetic-http-contract-fixture'}))
headers={'Authorization':'Bearer '+tokens[0],'X-MagicVVu-App-Key':os.environ['MAGICVVU_APP_API_KEY']}
other={**headers,'Authorization':'Bearer '+tokens[1]}
checks={}
try:
 with httpx.Client(base_url='http://127.0.0.1:8000',timeout=20,trust_env=False) as client:
  health=client.get('/api/v1/health',headers=headers).json();assert health['version']=='1.5.3'
  caps=client.get('/api/v1/agent/execution-capabilities',headers=headers,params={'household_id':str(home)}).json()
  assert caps['media_protocol']=='recognition-1' and not caps['photo_cloud_enhancement'] and not caps['voice_cloud_transcription']
  head=client.post('/api/v1/agent/conversation/reset',headers=headers,json={'household_id':str(home),'request_id':'p3-reset-'+uuid4().hex}).json()
  request='p3-stock-'+uuid4().hex
  response=client.post('/api/v1/agent/conversation-turns',headers=headers,json={'household_id':str(home),'request_id':request,
      'conversation_id':head['conversation_id'],'conversation_revision':head['conversation_revision'],'text':'家里有几个苹果','input_source':'voice'})
  assert response.status_code==200,response.status_code
  value=response.json();assert value['model_calls']==0 and '5' in value['reply']
  checks['transcribed_inventory_query_zero_model_calls']=True
  recovered=client.get('/api/v1/agent/conversation-turns/'+request,headers=headers,params={'household_id':str(home)})
  assert recovered.status_code==200;checks['conversation_recovery']=True
  route=f'/api/v1/households/{home}/recognitions/{recognition}'
  value=client.get(route,headers=headers).json();assert value['status']=='completed' and value['result']['items'][0]['quantity']=='5'
  checks['typed_recognition_read']=True
  assert client.get(route,headers=other).status_code==404;checks['cross_family_isolation']=True
  cancelled=client.post(route+'/cancel',headers=headers,json={'expected_revision':2})
  assert cancelled.status_code==200 and cancelled.json()['status']=='cancelled'
  assert client.post(route+'/cancel',headers=headers,json={'expected_revision':2}).json()['revision']==3
  checks['cancellation_replay']=True
  unavailable=client.post(f'/api/v1/households/{home}/recognitions',headers={**headers,'Content-Type':'image/jpeg'},
      params={'request_id':'p3-no-cloud-'+uuid4().hex,'kind':'image','consent':'true'},content=b'synthetic-no-cloud-request')
  assert unavailable.status_code==503;checks['unverified_provider_capability_remains_closed']=True
 with SessionLocal() as db:
  assert db.scalar(select(func.count()).select_from(InventoryItem).where(InventoryItem.household_id==home))==5
  assert db.scalar(select(func.count()).select_from(BusinessEvent).where(BusinessEvent.household_id==home))==0
 checks['no_unconfirmed_business_write']=True
finally:
 with SessionLocal.begin() as db:
  for uid in [user,outsider]:
   for session in db.scalars(select(AuthSession).where(AuthSession.user_id==uid)):session.revoked_at=datetime.now(timezone.utc)
print(json.dumps({'passed':all(checks.values()),'checks':checks,'synthetic_household_id':str(home),
 'synthetic_rows_retained_for_canary':True,'probe_tokens_revoked':True,'real_household_stock_modified':False,
 'real_media_benchmark':False,'provider_calls':0},ensure_ascii=True))
'''

if __name__=='__main__':
    remote='import subprocess,sys\np=subprocess.run(["docker","exec","-i","magicvvu-starter-backend-1","python","-B","-"],input='+repr(INNER.encode())+',capture_output=True)\nif p.returncode: raise SystemExit("P3 production probe failed; provider credentials suppressed")\nprint(p.stdout.decode())\n'
    p=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],input=remote.encode(),capture_output=True,timeout=90)
    if p.returncode:raise SystemExit('Production probe failed; no credentials returned')
    value=json.loads(p.stdout)
    folder=Path(__file__).resolve().parents[1]/'docs/versions/V1.5-P3/production'
    (folder/'probe.json').write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8');print(json.dumps(value))
