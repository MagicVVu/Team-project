"""Run the same 120 synthetic cases in immutable P1/P2 images, with no business tools."""
import argparse
import base64
import json
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parents[1]
REMOTE=r'''
import base64,json,subprocess,uuid
from pathlib import Path
job=Path('/home/magicvvu_ai/workspace/agent/.releases')/('p2-comparison-'+uuid.uuid4().hex[:10])
job.mkdir(mode=0o700);source=job/'source';source.mkdir()
for name,value in PAYLOAD['files'].items():
    p=source/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(base64.b64decode(value))
obj=json.loads(subprocess.check_output(['docker','inspect','magicvvu-starter-agent-1']))[0]
env=dict(value.split('=',1) for value in obj['Config']['Env'])
assert env.get('DEEPSEEK_API_KEY')
settings={key:env[key] for key in ('DEEPSEEK_API_KEY','LLM_MODEL') if key in env}
assert all('\n' not in value for value in settings.values())
private=job/'model.env';private.write_text(''.join(key+'='+value+'\n' for key,value in settings.items()));private.chmod(0o600)
pricing=subprocess.check_output(['docker','exec','magicvvu-starter-agent-1','cat','/app/agent/eval/pricing.json'])
(source/'pricing.json').write_bytes(pricing)
reports={}
variants=[('p2',PAYLOAD['candidate'])] if PAYLOAD.get('reuse_baseline') else [('p1','magicvvu/agent:v1.5-p1-7920f0308606'),('p2',PAYLOAD['candidate'])]
for variant,image in variants:
    assert image.startswith('magicvvu/agent:v1.5-p')
    output=job/variant;output.mkdir()
    args=['docker','run','--rm','--user','0:0','--cap-drop','ALL','--security-opt','no-new-privileges',
          '--memory','512m','--pids-limit','256','--env-file',str(private),'-e','PYTHONPATH=/app/agent',
          '-v',str(source)+':/p2eval:ro','-v',str(output)+':/results','--entrypoint','python',image,
          '-B','/p2eval/eval/v15_p2/run.py','--variant',variant,'--pricing','/p2eval/pricing.json','--output','/results']
    p=subprocess.Popen(args,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    for line in p.stdout:
        value=json.loads(line)
        if 'completed' in value:print(json.dumps(value),flush=True)
    stderr=p.stderr.read();p.wait()
    (job/(variant+'-error.log')).write_bytes(stderr)
    assert p.returncode==0,'Evaluation failed; see private server diagnostics'
    reports[variant]={'summary':json.loads((output/'summary.json').read_text()),'results':(output/'results.jsonl').read_text()}
print('FINAL '+json.dumps(reports),flush=True)
'''

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--candidate',required=True);parser.add_argument('--reuse-baseline',action='store_true');args=parser.parse_args()
    paths=['eval/v15_p2/cases.py','eval/v15_p2/run.py','eval/dialogue/run.py','eval/p3/fixtures.py']
    paths += [p for p in ['eval/__init__.py','eval/v15_p2/__init__.py','eval/dialogue/__init__.py','eval/p3/__init__.py'] if (ROOT/'agent'/p).is_file()]
    payload={'candidate':args.candidate,'reuse_baseline':args.reuse_baseline,'files':{p:base64.b64encode((ROOT/'agent'/p).read_bytes()).decode() for p in paths}}
    source='PAYLOAD='+repr(payload)+'\n'+REMOTE
    p=subprocess.Popen(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=10','magicvvu','sudo -n python3 -'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    p.stdin.write(source.encode());p.stdin.close()
    reports=None
    for line in p.stdout:
        if line.startswith(b'FINAL '):reports=json.loads(line[6:])
        else:print(line.decode().strip(),flush=True)
    stderr=p.stderr.read();p.wait()
    if p.returncode or reports is None:
        print(stderr.decode(errors='replace')[-1200:]);raise SystemExit(p.returncode or 1)
    target=ROOT/'docs/versions/V1.5-P2/validation/comparison';target.mkdir(parents=True,exist_ok=True)
    if args.reuse_baseline:
        reports['p1']={'summary':json.loads((target/'p1-summary.json').read_text()),'results':(target/'p1-results.jsonl').read_text(encoding='utf-8')}
    for variant,value in reports.items():
        (target/(variant+'-results.jsonl')).write_text(value['results'],encoding='utf-8')
        (target/(variant+'-summary.json')).write_text(json.dumps(value['summary'],indent=2)+'\n',encoding='utf-8')
    a,b=(reports[v]['summary'] for v in ['p1','p2'])
    comparison={'cases_per_variant':120,'same_model':a['model']==b['model'],'model':b['model'],
        'p1_behaviour_passed':a['behaviour_passed'],'p2_behaviour_passed':b['behaviour_passed'],
        'independent_human_rating':False,'synthetic_business_data':True,'production_writes':False,
        'p1_p95_ms':a['p95_ms'],'p2_p95_ms':b['p95_ms'],'candidate':args.candidate}
    (target/'comparison.json').write_text(json.dumps(comparison,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(comparison,indent=2))
