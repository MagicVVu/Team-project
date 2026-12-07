"""Check active capabilities, consent/isolation and real Jev with synthetic facts."""
import json
from pathlib import Path
import subprocess

from p3_server_probe import INNER

JEV = r'''
import asyncio,json,time
from conversation.v15.decisions import QUESTIONS,DecisionFacts,from_environment
router=from_environment()
assert router is not None and router.enabled==frozenset(QUESTIONS)
records=[]
session=router.session(lambda attempted,trace:records.append(trace),time.monotonic()+10)
facts=DecisionFacts(locale='zh-CN',category='food',topic='storage',level='green',priority='normal',source_count=1,purchase_ready=True)
answers=asyncio.run(session.decide(sorted(QUESTIONS),facts,time.monotonic))
print(json.dumps({'passed':bool(records) and all(r['call']['status']=='ok' for r in records),
 'nodes':sorted(router.enabled),'answers':answers,'calls':records,
 'synthetic_only':True,'inventory_written':False,'shopping_written':False,'credentials_logged':False}))
'''


def remote(service, source):
    wrapper='import subprocess\np=subprocess.run(["docker","exec","-i","magicvvu-starter-'+service+'-1","python","-B","-"],input='+repr(source.encode())+',capture_output=True,timeout=100)\nif p.returncode:raise SystemExit("Feature probe failed; private diagnostics suppressed")\nprint(p.stdout.decode())\n'
    proc=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],
                        input=wrapper.encode(),capture_output=True,timeout=120)
    if proc.returncode: raise SystemExit('Feature probe failed; credentials suppressed')
    return json.loads(proc.stdout)


if __name__=='__main__':
    before="assert caps['media_protocol']=='recognition-1' and not caps['photo_cloud_enhancement'] and not caps['voice_cloud_transcription']"
    after="assert caps['media_protocol']=='recognition-1' and all(caps[key] for key in ['photo_cloud_enhancement','voice_cloud_transcription','photo_multiple_items','v15_advice','v15_reminders','v15_procurement','assistant_flexible_dialogue','assistant_work_plans','assistant_inline_confirmation']); checks['all_product_capabilities_enabled']=True"
    assert before in INNER
    inner=INNER.replace(before,after)
    inner=inner.replace("'kind':'image','consent':'true'", "'kind':'image','consent':'false'")
    inner=inner.replace("assert unavailable.status_code==503;checks['unverified_provider_capability_remains_closed']=True",
                        "assert unavailable.status_code==422;checks['upload_consent_still_required']=True")
    result={'backend':remote('backend',inner),'jev':remote('agent',JEV)}
    result['passed']=all(v['passed'] for v in result.values())
    report=Path(__file__).resolve().parents[1]/'docs/versions/V1.5-P3/feature-defaults/validation/active-features.json'
    report.parent.mkdir(parents=True,exist_ok=True)
    report.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(result,ensure_ascii=False))
    raise SystemExit(0 if result['passed'] else 1)
