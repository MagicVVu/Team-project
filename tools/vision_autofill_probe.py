"""Real vision smoke checks using attributed public photos and synthetic labels.

Dedicated temporary test identity; no inventory commit or household data upload.
This is functional verification, not the 160-photo accuracy benchmark.
"""
import base64
import argparse
import io
import json
from pathlib import Path
import subprocess

from PIL import Image, ImageDraw, ImageFont

ROOT=Path(__file__).resolve().parents[1]
SAMPLES=ROOT/'.cache/vision-autofill-samples'
REPORT=ROOT/'docs/versions/V1.5-P4/validation'

INNER=r'''
import base64,json,os,secrets,time
from datetime import datetime,timedelta,timezone
from uuid import uuid4
import httpx
from sqlalchemy import select,func
from app.database import SessionLocal
from app.models import User,Household,HouseholdMember,AuthSession,InventoryItem,ShoppingListItem,ShoppingList
from app.security import digest_token
from app.execution_models import BusinessEvent

uid,hid=uuid4(),uuid4();token=secrets.token_urlsafe(32)
with SessionLocal.begin() as db:
 db.add(User(id=uid,email='vision-autofill-'+uid.hex+'@example.invalid',password_hash='not-a-login',display_name='Vision synthetic validation'))
 db.flush();db.add(Household(id=hid,name='Vision synthetic validation',created_by_user_id=uid));db.flush()
 db.add(HouseholdMember(household_id=hid,user_id=uid,role='owner'))
 db.add(AuthSession(user_id=uid,token_hash=digest_token(token),expires_at=datetime.now(timezone.utc)+timedelta(minutes=10)))
headers={'Authorization':'Bearer '+token,'X-MagicVVu-App-Key':os.environ['MAGICVVU_APP_API_KEY']}
results=[]
try:
 with httpx.Client(base_url='http://127.0.0.1:8000',headers=headers,timeout=35,trust_env=False) as client:
  health=client.get('/api/v1/health').json()
  assert health['version']=='1.5.4' and health['maintenance_release']=='V1.5-P4'
  route=f'/api/v1/households/{hid}/recognitions'
  for case in CASES:
   request='vision-'+uuid4().hex;start=time.monotonic()
   response=client.post(route,params={'request_id':request,'kind':'image','purpose':'inventory','locale':'zh-CN','consent':'true'},
      headers={'Content-Type':'image/jpeg'},content=base64.b64decode(case['data']))
   assert response.status_code==202,'recognition_create_'+str(response.status_code)
   value=response.json();until=time.monotonic()+50
   while value['status'] in {'queued','running'} and time.monotonic()<until:
    time.sleep(.4);response=client.get(route+'/by-request/'+request);assert response.status_code==200;value=response.json()
   items=(value.get('result') or {}).get('items',[])
   apple=[r for r in items if '苹果' in r['name'] or 'apple' in r['name'].lower()]
   soap=[r for r in items if any(x in r['name'].lower() for x in ['洗洁','洗碗','dishwash','dish soap'])]
   milk=[r for r in items if '奶' in r['name'] or 'milk' in r['name'].lower()]
   if case['id']=='apple':ok=bool(apple) and apple[0]['quantity']=='1' and not apple[0]['expiry']
   elif case['id']=='soap':ok=bool(soap) and soap[0]['quantity']=='1' and soap[0]['category']=='household'
   elif case['id']=='label':ok=bool(milk) and milk[0]['quantity']=='1' and '250' in milk[0]['specification'] and milk[0]['expiry']=='2027-03-01' and milk[0]['production_date']=='2026-12-01'
   else:ok=bool(apple) and apple[0]['quantity']=='2' and bool(soap) and soap[0]['quantity']=='1'
   results.append({'id':case['id'],'status':value['status'],'passed':value['status']=='completed' and ok,
      'items':items,'elapsed_ms':round((time.monotonic()-start)*1000),'provider_calls':(value.get('result') or {}).get('provider_calls',0)})
 with SessionLocal() as db:
  assert db.scalar(select(func.count()).select_from(InventoryItem).where(InventoryItem.household_id==hid))==0
  assert db.scalar(select(func.count()).select_from(ShoppingListItem).join(ShoppingList).where(ShoppingList.household_id==hid))==0
  assert db.scalar(select(func.count()).select_from(BusinessEvent).where(BusinessEvent.household_id==hid))==0
finally:
 with SessionLocal.begin() as db:
  for auth in db.scalars(select(AuthSession).where(AuthSession.user_id==uid)):auth.revoked_at=datetime.now(timezone.utc)
print(json.dumps({'release':'V1.5-P4','version':'1.5.4','passed':all(x['passed'] for x in results),'cases':results,'real_household_modified':False,
 'inventory_written':False,'shopping_written':False,'probe_tokens_revoked':True,'formal_benchmark':False},ensure_ascii=True))
'''


def jpeg(image):
    image=image.convert('RGB');image.thumbnail((1600,1600))
    out=io.BytesIO();image.save(out,'JPEG',quality=88)
    return base64.b64encode(out.getvalue()).decode()


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--report-dir',type=Path,default=REPORT)
    args=parser.parse_args()
    REPORT=args.report_dir.resolve()
    if not REPORT.is_relative_to(ROOT):raise SystemExit('Report directory must stay within the repository')
    apple=Image.open(SAMPLES/'red-apple.jpg');soap=Image.open(SAMPLES/'dish-soap.jpg')
    label=Image.new('RGB',(1000,900),'white');draw=ImageDraw.Draw(label)
    draw.rounded_rectangle((140,35,860,865),radius=20,fill='#daf1fa',outline='#14628a',width=8)
    font=ImageFont.truetype('C:/Windows/Fonts/arial.ttf',48)
    for y,line in [(100,'OAT MILK'),(235,'1 carton'),(355,'NET 250 ml'),(525,'MFG 2026-12-01'),(650,'EXP 2027-03-01')]:draw.text((190,y),line,fill='black',font=font)
    group=Image.new('RGB',(1600,850),'white')
    for x,image in [(0,apple),(480,apple),(960,soap)]:
        tile=image.copy();tile.thumbnail((480,800));group.paste(tile,(x,25))
    cases=[{'id':name,'data':jpeg(image)} for name,image in [('apple',apple),('soap',soap),('label',label),('multiple',group)]]
    code='CASES='+repr(cases)+'\n'+INNER
    wrapper='import subprocess\np=subprocess.run(["docker","exec","-i","magicvvu-starter-backend-1","python","-B","-"],input='+repr(code.encode())+',capture_output=True,timeout=230)\nif p.returncode:raise SystemExit("Vision probe failed; private diagnostics suppressed")\nprint(p.stdout.decode())'
    proc=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],
                        input=wrapper.encode(),capture_output=True,timeout=250)
    if proc.returncode:raise SystemExit('Vision integration probe failed; credentials suppressed')
    result=json.loads(proc.stdout);REPORT.mkdir(parents=True,exist_ok=True)
    (REPORT/'real-vision-smoke.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(result,ensure_ascii=True))
    raise SystemExit(0 if result['passed'] else 1)
