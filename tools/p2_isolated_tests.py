"""Run migration and integration tests on a disposable, unexposed server PostgreSQL."""
import argparse
import base64
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT/'agent'))
from integration.source_manifest import manifest

REMOTE = r'''
import io,json,os,secrets,subprocess,tarfile,time,uuid
from pathlib import Path
tag=PAYLOAD['image']
assert tag.startswith(('magicvvu/backend:v1.5-p2-','magicvvu/backend:v1.5-p3-'))
job='mewstow-p2-test-'+uuid.uuid4().hex[:10]
folder=Path('/home/magicvvu_ai/workspace/agent/.releases')/job
folder.mkdir(mode=0o700)
for name,encoded in PAYLOAD['files'].items():
    target=folder/name
    assert target.resolve().is_relative_to(folder.resolve())
    target.parent.mkdir(parents=True,exist_ok=True)
    import base64
    target.write_bytes(base64.b64decode(encoded))
def run(args,timeout=180):
    p=subprocess.run(args,capture_output=True,timeout=timeout)
    if p.returncode:
        (folder/'last-error.log').write_bytes(p.stdout+p.stderr)
        raise RuntimeError('Isolated test command failed; private diagnostics: '+str(folder/'last-error.log'))
    return p.stdout
recipe='FROM '+tag+'\nUSER root\nRUN python -m pip install --no-cache-dir --index-url https://mirrors.aliyun.com/pypi/simple/ pytest==8.4.2\n'
stream=io.BytesIO()
with tarfile.open(fileobj=stream,mode='w') as archive:
    info=tarfile.TarInfo('Dockerfile');info.size=len(recipe.encode());archive.addfile(info,io.BytesIO(recipe.encode()))
image='magicvvu/p2-integration:'+job
p=subprocess.run(['docker','build','--pull=false','-t',image,'-'],input=stream.getvalue(),capture_output=True,timeout=300)
(folder/'build.log').write_bytes(p.stdout+p.stderr)
assert p.returncode==0,'Isolated test image build failed'
password=secrets.token_hex(24)
network=job+'-net'; database=job+'-db'
run(['docker','network','create','--label','mewstow.p2.test=true',network])
try:
    run(['docker','run','-d','--name',database,'--label','mewstow.p2.test=true','--network',network,'--network-alias','db',
         '--memory','512m','--tmpfs','/var/lib/postgresql/data:rw,nosuid,size=512m',
         '-e','POSTGRES_USER=p2_test','-e','POSTGRES_PASSWORD='+password,'-e','POSTGRES_DB=magicvvu_p7_execution_test',
         'public.ecr.aws/docker/library/postgres:17'])
    for _ in range(60):
        ready=subprocess.run(['docker','exec',database,'pg_isready','-U','p2_test'],capture_output=True)
        if ready.returncode==0:break
        time.sleep(1)
    assert ready.returncode==0
    base=['docker','run','--rm','--network',network,'--cap-drop','ALL','--security-opt','no-new-privileges',
          '--memory','768m','--pids-limit','256','-v',str(folder)+':/p2tests',
          '-e','PYTHONPATH=/app','-e','DB_HOST=db','-e','DB_USER=p2_test','-e','DB_PASSWORD='+password,
          '-e','DB_NAME=magicvvu_p7_execution_test','-e','PHYSICAL_INVENTORY_PG_TEST=yes','--entrypoint','python',image]
    migration=run(base+['-B','-m','alembic','upgrade','head'])
    tests=subprocess.run(base+['-B','-m','pytest','/p2tests/backend/server/tests/test_work_plans.py',
          *(['/p2tests/backend/server/tests/test_media.py'] if tag.startswith('magicvvu/backend:v1.5-p3-') else []),
          '/p2tests/backend/server/tests/test_v15_procurement.py','/p2tests/backend/server/tests/test_v15_reminders.py',
          '/p2tests/backend/server/tests/test_butler.py',
          '-q','--tb=short','-p','no:cacheprovider','--basetemp=/p2tests/tmp','--junitxml=/p2tests/junit.xml'],capture_output=True,timeout=240)
    (folder/'tests.log').write_bytes(tests.stdout+tests.stderr)
    result={'production_database_accessed':False,'migration_exit_code':0,'migration_head':'20261205_0017' if tag.startswith('magicvvu/backend:v1.5-p3-') else '20261130_0016',
            'tests_exit_code':tests.returncode,'test_output':tests.stdout.decode(errors='replace')[-5000:],
            'junit_xml':(folder/'junit.xml').read_text() if (folder/'junit.xml').is_file() else None}
finally:
    obj=json.loads(run(['docker','inspect',database]))[0]
    assert obj['Config']['Labels'].get('mewstow.p2.test')=='true' and database.startswith('mewstow-p2-test-')
    run(['docker','rm','-f','-v',database])
    run(['docker','network','rm',network])
result['disposable_database_removed']=True
print(json.dumps(result))
'''

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--image', required=True)
    parser.add_argument('--report-dir', default='docs/versions/V1.5-P2/validation')
    args = parser.parse_args()
    files = {'backend/server/tests/'+p.name:base64.b64encode(p.read_bytes()).decode() for p in (ROOT/'backend/server/tests').glob('*.py')}
    files.update({'agent/'+p:base64.b64encode((ROOT/'agent'/p).read_bytes()).decode() for p in manifest()['files'] if not p.startswith('Dockerfile')})
    source = 'PAYLOAD='+repr({'image':args.image,'files':files})+'\n'+REMOTE
    p = subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=10','magicvvu','sudo -n python3 -'],input=source.encode(),capture_output=True,timeout=900)
    if p.returncode:
        print(p.stderr.decode(errors='replace')[-1500:]);raise SystemExit(p.returncode)
    report=json.loads(p.stdout)
    target=ROOT/args.report_dir;target.mkdir(parents=True,exist_ok=True)
    if report.get('junit_xml'):(target/'postgres-tests.xml').write_text(report.pop('junit_xml'),encoding='utf-8')
    (target/'postgres.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    print(report['test_output']);raise SystemExit(report['tests_exit_code'])
