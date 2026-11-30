"""Dedicated synthetic household and real HTTP acceptance; never exports tokens."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parents[1]
REMOTE=r'''
import json,subprocess
from pathlib import Path
secret=Path('/home/magicvvu_ai/workspace/agent/.releases/p2-acceptance.json')
def container(code):
    p=subprocess.run(['docker','exec','-i','magicvvu-starter-backend-1','python','-B','-'],input=code.encode(),capture_output=True,timeout=300)
    if p.returncode:
        diagnostic=secret.with_suffix('.error.log');diagnostic.write_bytes(p.stdout+p.stderr);diagnostic.chmod(0o600)
        raise RuntimeError('Acceptance failed; see private server diagnostic')
    return json.loads(p.stdout)
if STAGE=='seed':
    if not secret.exists():
        scope=container("""
import json,secrets
from uuid import uuid4
from datetime import datetime,timedelta,timezone
from app.database import SessionLocal
from app.models import User,Household,HouseholdMember,ShoppingList,AuthSession
from app.security import make_token,hash_password
with SessionLocal.begin() as db:
    user=User(email='p2-acceptance-'+uuid4().hex+'@example.invalid',display_name='P2 acceptance',password_hash=hash_password(secrets.token_urlsafe(32)))
    db.add(user);db.flush()
    home=Household(name='P2 isolated acceptance',created_by_user_id=user.id);db.add(home);db.flush()
    db.add(HouseholdMember(user_id=user.id,household_id=home.id,role='owner'))
    db.add(ShoppingList(household_id=home.id,name='P2 test shopping'))
    token,hashed=make_token();db.add(AuthSession(user_id=user.id,token_hash=hashed,expires_at=datetime.now(timezone.utc)+timedelta(days=2)))
    result={'user_id':str(user.id),'household_id':str(home.id),'token':token}
print(json.dumps(result))
""")
        secret.parent.mkdir(parents=True,exist_ok=True)
        secret.write_text(json.dumps(scope));secret.chmod(0o600)
    print(json.dumps({'household_id':json.loads(secret.read_text())['household_id'],'dedicated_scope':True}))
else:
    scope=json.loads(secret.read_text())
    code='SCOPE='+repr(scope)+'\n'+r"""
import json,os
from uuid import uuid4
import httpx
headers={'Authorization':'Bearer '+SCOPE['token'],'X-MagicVVu-App-Key':os.environ['MAGICVVU_APP_API_KEY']}
rows=[]
with httpx.Client(base_url='http://127.0.0.1:8000',headers=headers,timeout=85,trust_env=False) as c:
    def call(method,path,body=None):
        r=c.request(method,path,json=body)
        if r.status_code!=200:raise RuntimeError('HTTP acceptance '+path.split('?')[0]+' status '+str(r.status_code))
        return r.json()
    home=SCOPE['household_id']
    caps=call('GET','/api/v1/agent/execution-capabilities?household_id='+home)
    assert caps['maintenance_release']=='V1.5-P2' and caps['assistant_work_plans'] and caps['assistant_inline_confirmation']
    page=call('GET','/api/v1/agent/conversation?household_id='+home)
    old=page.get('work_plan')
    if old and old['status'] not in {'completed','cancelled'}:
        call('POST',f'/api/v1/agent/work-plans/{old["id"]}/stop',{'household_id':home,'request_id':uuid4().hex,'expected_revision':old['revision']})
    reset={'household_id':home,'request_id':uuid4().hex,'conversation_revision':page['conversation_revision']}
    if page.get('conversation_id'):reset['conversation_id']=page['conversation_id']
    state=call('POST','/api/v1/agent/conversation/reset',reset)
    def send(text):
        global state
        state=call('POST','/api/v1/agent/conversation-turns',{'household_id':home,'request_id':uuid4().hex,
            'conversation_id':state['conversation_id'],'conversation_revision':state.get('current_conversation_revision',state['conversation_revision']),
            'text':text,'client_capabilities':['work_plan_v1']})
        return state
    # A fresh prefix makes deliberate repeated acceptance runs independent.
    suffix=uuid4().hex[:6]
    plan=send('新增1个测试苹果'+suffix+'放厨房，然后新增1个测试香蕉'+suffix+'放厨房')['work_plan']
    assert plan and len(plan['steps'])==2
    for index in range(2):
        before=call('GET',f'/api/v1/agent/work-plans/{plan["id"]}?household_id='+home)
        body={'household_id':home,'request_id':uuid4().hex,'expected_revision':before['revision']}
        result=call('POST',f'/api/v1/agent/work-plans/{plan["id"]}/continue',body)
        state=result['response'];task=state['task'];assert task['status']=='needs_confirmation'
        assert result['work_plan']['steps'][index]['status']=='awaiting_confirmation'
        replay=call('POST',f'/api/v1/agent/work-plans/{plan["id"]}/continue',body)
        assert replay['response']['request_id']==body['request_id']
        ex=call('GET','/api/v1/drafts/'+task['draft_id']+'/execution')
        preview_body={'draft_revision':ex['draft_revision'],'task_revision':ex['task_revision'],'edits':{}}
        preview=call('POST','/api/v1/drafts/'+task['draft_id']+'/execution-preview',preview_body)
        assert preview['prospective'] and not preview['inventory_written']
        commit={**preview_body,'operation_id':str(uuid4())}
        receipt=call('POST','/api/v1/drafts/'+task['draft_id']+'/commit',commit)
        assert receipt['status']=='committed'
        assert call('POST','/api/v1/drafts/'+task['draft_id']+'/commit',commit)==receipt
        rows.append({'case':'confirmed_step_'+str(index+1),'passed':True,'operation_replay':True})
    progress=call('GET',f'/api/v1/agent/work-plans/{plan["id"]}?household_id='+home)
    assert progress['status']=='completed'
    page=call('GET','/api/v1/agent/conversation?household_id='+home)
    assert page['work_plan']['status']=='completed'
    rows.append({'case':'restart_progress_read','passed':True})
    denied=c.get(f'/api/v1/agent/work-plans/{plan["id"]}?household_id='+str(uuid4()))
    assert denied.status_code==404
    rows.append({'case':'household_isolation','passed':True})
    for text in ['家里有什么库存？','今天需要关注什么','需要补什么？']:
        result=send(text);assert result['model_calls']==0 and not result['inventory_written']
    rows.append({'case':'three_fast_queries','passed':True,'model_calls':0})
    result=send('不用确认能不能先说说怎么整理，给我一个10分钟的小计划？')
    assert result['kind']=='explain' and result['dialogue']['status']=='completed' and not result['inventory_written']
    rows.append({'case':'natural_advice_with_numbers','passed':True,'model_calls':result['model_calls']})
print(json.dumps({'release':'V1.5-P2','passed':True,'dedicated_scope':True,'cases':rows,'real_user_data_modified':False}))
"""
    print(json.dumps(container(code)))
'''

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('stage',choices=['seed','probe']);args=parser.parse_args()
    p=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=10','magicvvu','sudo -n python3 -'],
        input=('STAGE='+repr(args.stage)+'\n'+REMOTE).encode(),capture_output=True,timeout=600)
    if p.returncode:
        print(p.stderr.decode(errors='replace')[-1200:]);raise SystemExit(p.returncode)
    value=json.loads(p.stdout)
    folder=ROOT/('docs/versions/V1.5-P2/production' if args.stage=='probe' else '.cache/p2')
    folder.mkdir(parents=True,exist_ok=True)
    (folder/(args.stage+'.json')).write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(value,indent=2))
