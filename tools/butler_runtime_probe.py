"""Read-only live smoke checks; report no household IDs or inventory contents."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REMOTE = r'''
import json, subprocess

def container(service, code):
    proc = subprocess.run(['docker', 'exec', 'magicvvu-starter-'+service+'-1', 'python', '-B', '-c', code],
                          capture_output=True, timeout=240)
    if proc.returncode:
        raise RuntimeError('Probe failed inside '+service)
    return json.loads(proc.stdout)

# Select an existing active scope without exposing it in reports; never create test business rows.
scope = container('backend', """
import json
from sqlalchemy import select, text
from app.database import SessionLocal
from app.models import User, HouseholdMember
with SessionLocal() as db:
    db.execute(text('SET TRANSACTION READ ONLY'))
    row = db.execute(select(User.id, HouseholdMember.household_id).join(HouseholdMember)
                     .where(User.is_active.is_(True)).order_by(User.created_at).limit(1)).first()
    print(json.dumps({'user_id': str(row[0]), 'household_id': str(row[1])} if row else None))
""")
assert scope, 'No existing active household available for read-only verification'
code = 'SCOPE = '+repr(scope)+'\n'+r"""
import json, os, time
from datetime import datetime, timezone
from uuid import uuid4
import httpx

headers = {'Authorization': 'Bearer '+os.environ['AI_SERVICE_TOKEN'],
           'X-User-Id': SCOPE['user_id'], 'X-Household-Id': SCOPE['household_id']}
cases = [('overview_zh', '家里有什么库存？', 'zh-CN'),
         ('attention_zh', '今天需要关注什么', 'zh-CN'),
         ('shopping_zh', '需要补什么？', 'zh-CN'),
         ('overview_en', 'What do we have at home?', 'en'),
         ('attention_en', 'What expires soon?', 'en'),
         ('shopping_en', 'What should I buy?', 'en'),
         ('natural_overview', '帮我梳理一下家里的库存情况', 'zh-CN'),
         ('organizing', '有点懒得整理，怎么才能轻松点？', 'zh-CN'),
         ('compound', '帮我看看家里的情况，再看看采购清单', 'zh-CN')]
rows = []
with httpx.Client(timeout=65, trust_env=False) as client:
    for name, question, locale in cases:
        context = {'scope': SCOPE, 'conversation_id': str(uuid4()), 'revision': 0, 'locale': locale,
                   'trusted_now': datetime.now(timezone.utc).isoformat()}
        started = time.monotonic()
        response = client.post('http://127.0.0.1:8767/agent/dialogue/run', headers=headers,
                               json={'text': question, 'request_id': 'butler-smoke-'+uuid4().hex, 'context': context})
        value = response.json() if response.status_code == 200 else {}
        result = (value.get('resolved') or {}).get('result') or {}
        snap = result.get('household_overview')
        rows.append({'case': name, 'http_status': response.status_code, 'status': value.get('status'),
            'stop_reason': value.get('stop_reason'), 'model_calls': value.get('model_calls'),
            'tool_reads': value.get('tool_reads'), 'elapsed_ms': round((time.monotonic()-started)*1000),
            'read_kinds': sorted({read['kind'] for plan in value.get('verified_plans', []) for read in plan.get('reads', [])}),
            'overview_present': bool(snap), 'scope_checked': snap.get('scope') == SCOPE if snap else None,
            'writes': bool(value.get('inventory_writes') or value.get('shopping_writes')),
            'object_reference': bool((value.get('resolved') or {}).get('reference')),
            'error_code': value.get('error_code')})
    backend = os.environ['BACKEND_BASE_URL'].rstrip('/')
    tool_headers = {'Authorization': 'Bearer '+os.environ['BACKEND_TOOL_TOKEN'],
                    'X-User-Id': str(uuid4()), 'X-Household-Id': SCOPE['household_id']}
    denied = client.get(backend+'/internal/v1/v15/household-overview', headers=tool_headers)
    unauthenticated = client.get(backend+'/internal/v1/v15/household-overview')
passed = all(r['http_status'] == 200 and r['status'] == 'completed' and not r['writes'] for r in rows)
passed = passed and all(r['model_calls'] == 0 and r['scope_checked'] and not r['object_reference'] for r in rows[:6])
passed = passed and rows[6]['scope_checked'] and denied.status_code == 404 and unauthenticated.status_code in {401,403,422}
passed = passed and {'overview', 'shopping'} <= set(rows[-1]['read_kinds'])
print(json.dumps({'passed': bool(passed), 'cases': rows, 'nonmember_status': denied.status_code,
                  'unauthenticated_status': unauthenticated.status_code}))
"""
print(json.dumps(container('agent', code)))
'''

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--report-dir', default='docs/versions/V1.5/production/butler')
    args = parser.parse_args()
    result = subprocess.run(['ssh', '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', 'magicvvu',
                             'sudo -n /usr/bin/python3 -'], input=REMOTE.encode(), capture_output=True, timeout=300)
    if result.returncode:
        raise SystemExit('Live probe failed; no private diagnostics were printed.')
    report = json.loads(result.stdout)
    target = ROOT/args.report_dir/'runtime-probes.json'
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False, indent=2))
    raise SystemExit(0 if report['passed'] else 1)
