"""Real HTTP acceptance on a private synthetic five-apple household."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REMOTE = r'''
import json, subprocess
from pathlib import Path
private = Path('/home/magicvvu_ai/workspace/agent/.releases/experience-20261204.json')
def container(code):
    p = subprocess.run(['docker','exec','-i','magicvvu-starter-backend-1','python','-B','-'], input=code.encode(),capture_output=True,timeout=180)
    if p.returncode:
        path=private.with_suffix('.error.log');path.write_bytes(p.stdout+p.stderr);path.chmod(0o600)
        raise RuntimeError('Experience check failed; private diagnostics retained')
    return json.loads(p.stdout)
if STAGE == 'seed':
    if not private.exists():
        scope=container(r"""
import json,secrets
from uuid import uuid4
from datetime import datetime,timedelta,timezone
from app.database import SessionLocal
from app.models import User,Household,HouseholdMember,ShoppingList,AuthSession,InventoryItem
from app.security import make_token,hash_password
with SessionLocal.begin() as db:
    user=User(email='experience-'+uuid4().hex+'@example.invalid',display_name='Assistant experience fixture',password_hash=hash_password(secrets.token_urlsafe(32)))
    db.add(user);db.flush()
    home=Household(name='Assistant experience fixture 20261204',created_by_user_id=user.id);db.add(home);db.flush()
    db.add(HouseholdMember(user_id=user.id,household_id=home.id,role='owner'))
    db.add(ShoppingList(household_id=home.id,name='Fixture shopping'))
    today=datetime.now(timezone.utc).date()
    for i in range(5):
        db.add(InventoryItem(household_id=home.id,name='苹果',unit='个',category='食品',status='ACTIVE',version=1,
            storage_location='冰箱' if i==0 else '储物柜',expires_on=today+timedelta(days=30+i)))
    token,hashed=make_token();db.add(AuthSession(user_id=user.id,token_hash=hashed,expires_at=datetime.now(timezone.utc)+timedelta(days=2)))
    result={'user_id':str(user.id),'household_id':str(home.id),'token':token}
print(json.dumps(result))
""")
        private.write_text(json.dumps(scope));private.chmod(0o600)
    if QAMODE:
        setup_scope=json.loads(private.read_text())
        container('HOME='+repr(setup_scope['household_id'])+'\n'+r"""
import json
from uuid import UUID
from decimal import Decimal
from sqlalchemy import select
from app.database import SessionLocal
from app.models import Household,ShoppingList,ShoppingListItem
with SessionLocal.begin() as db:
    home=db.get(Household,UUID(HOME));assert home.name=='Assistant experience fixture 20261204'
    target=db.scalar(select(ShoppingList).where(ShoppingList.household_id==home.id))
    found=db.scalar(select(ShoppingListItem).where(ShoppingListItem.shopping_list_id==target.id,ShoppingListItem.name=='问答验收苹果'))
    if not found:
        for i in range(7):
            db.add(ShoppingListItem(shopping_list_id=target.id,name='问答验收苹果',quantity=Decimal(1),unit='盒' if i==0 else '个'))
print(json.dumps({'synthetic_shopping_fixture_ready':True}))
""")
    print(json.dumps({'household_id':json.loads(private.read_text())['household_id'],'dedicated_scope':True}))
else:
    scope=json.loads(private.read_text())
    code='SCOPE='+repr(scope)+'\nQAMODE='+repr(QAMODE)+'\n'+r"""
import json,os
from uuid import uuid4
import httpx
with httpx.Client(base_url='http://127.0.0.1:8000',headers={'Authorization':'Bearer '+SCOPE['token'],
        'X-MagicVVu-App-Key':os.environ['MAGICVVU_APP_API_KEY']},timeout=85,trust_env=False) as c:
    home=SCOPE['household_id']
    def call(method,path,body=None):
        r=c.request(method,path,json=body)
        assert r.status_code==200, 'Unexpected HTTP '+str(r.status_code)
        return r.json()
    page=call('GET','/api/v1/agent/conversation?household_id='+home)
    reset={'household_id':home,'request_id':uuid4().hex,'conversation_revision':page['conversation_revision']}
    if page.get('conversation_id'):reset['conversation_id']=page['conversation_id']
    state=call('POST','/api/v1/agent/conversation/reset',reset)
    turns=0
    def send(text,locale='zh-CN'):
        global state,turns
        turns+=1
        state=call('POST','/api/v1/agent/conversation-turns',{'household_id':home,'request_id':uuid4().hex,
            'conversation_id':state['conversation_id'],'conversation_revision':state.get('current_conversation_revision',state['conversation_revision']),
            'text':text,'locale':locale,'client_capabilities':['work_plan_v1']})
        assert not state['inventory_written'] and not state.get('shopping_written',False)
        assert 'ACTIVE' not in state['reply'] and 'SUMMARY_OBJECT_' not in state['reply']
        domain=(state.get('task') or {}).get('result') or {}
        if domain.get('status')=='answered' and len(domain.get('facts') or [])>1:
            assert domain.get('grouped_read'), 'A grouped read must not attest hidden ordinals'
        return state
    overview=send('你可以帮我看看我的库存里有什么吗')
    assert overview['reply']=='家里有5个苹果。' and overview['model_calls']==0
    selection=send('第一个苹果')
    task=selection['task'];assert task['status']=='needs_clarification'
    candidates=task['result']['candidates']
    assert len({r['id'] for r in candidates})==5 and len({r['location'] for r in candidates})==2
    assert len({r['label_expiry'] for r in candidates})==5
    selected=send('第二个')
    assert selected['task']['result']['facts'][0]['id']==candidates[1]['id']
    assert len(selected['task']['result']['facts'])==1
    individual=send('核对它的数量')
    assert individual['reply']=='苹果有1个。' and individual['model_calls']==0
    assert individual['task']['result']['facts'][0]['id']==candidates[1]['id']
    counted=send('苹果还剩多少')
    assert '5' in counted['reply'] and len(counted['reply'])<35 and counted['model_calls']==0
    assert '未分组' not in counted['reply']
    checks=[]
    if QAMODE:
        located=send('苹果在哪里')
        assert located['dialogue']['status']=='completed' and located['model_calls']==0
        assert len(located['reply'].splitlines())==2 and '冰箱' in located['reply'] and '储物柜' in located['reply']
        assert len(located['task']['result']['facts'])==5 and located['task']['result']['grouped_read']
        expiry=send('苹果什么时候到期')
        assert expiry['dialogue']['status']=='completed' and expiry['model_calls']==0
        assert '开封' not in expiry['reply'] and len(expiry['reply'].splitlines())==1
        assert '最早' in expiry['reply'] and '最晚' in expiry['reply']
        choose=send('第二个苹果');assert choose['task']['status']=='needs_clarification'
        choices=choose['task']['result']['candidates']
        chosen=send('第二个');assert chosen['task']['result']['facts'][0]['id']==choices[1]['id']
        shopping=send('采购清单有什么')
        assert shopping['model_calls']==0 and '6个' in shopping['reply'] and '1盒' in shopping['reply']
        assert shopping['reply'].count('问答验收苹果')==2
        checks.extend([{'question':'苹果在哪里','reply':located['reply']},
            {'question':'苹果什么时候到期','reply':expiry['reply']},
            {'question':'采购清单有什么','reply':shopping['reply']}])
        for text,locale in [('What is on the shopping list?','en'),('Where are the apples?','en'),
                ('苹果为什么需要关注','zh-CN'),('苹果还能用几天','zh-CN'),('谢谢','zh-CN')]:
            value=send(text,locale)
            if text=='苹果还能用几天':
                assert '待购' not in value['reply'], 'A usage question must not ask for shopping linkage'
            import re
            assert not re.search(r'\b[A-Z][A-Z0-9]+_[A-Z0-9_]+\b|\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f-]{22}\b',value['reply'])
            checks.append({'question':text,'reply':value['reply'],'model_calls':value['model_calls'],'status':value['dialogue']['status']})
print(json.dumps({'passed':True,'dedicated_scope':True,'real_user_data_modified':False,'business_writes':False,
    'overview_reply':overview['reply'],'quantity_reply':counted['reply'],
    'selection_reply':selection['reply'],'selected_reply':selected['reply'],'individual_reply':individual['reply'],
    'candidates':5,'individual_differences_preserved':True,'ordinal_bound_to_displayed_candidate':True,'common_query_model_calls':0,'conversation_turns':turns,'qa_cases':checks}))
"""
    print(json.dumps(container(code)))
'''

if __name__ == '__main__':
    parser=argparse.ArgumentParser();parser.add_argument('stage',choices=['seed','probe'])
    parser.add_argument('--report-dir',default='docs/versions/V1.5-P2/followups/2026-12-04/production')
    parser.add_argument('--qa',action='store_true')
    args=parser.parse_args()
    p=subprocess.run(['ssh','-o','BatchMode=yes','magicvvu','sudo -n python3 -'],input=('STAGE='+repr(args.stage)+'\nQAMODE='+repr(args.qa)+'\n'+REMOTE).encode(),capture_output=True,timeout=300)
    if p.returncode:
        print(p.stderr.decode(errors='replace')[-800:]);raise SystemExit(p.returncode)
    value=json.loads(p.stdout)
    target=ROOT/args.report_dir;target.mkdir(parents=True,exist_ok=True)
    (target/(args.stage+'.json')).write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(value))
