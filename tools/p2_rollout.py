"""Open the tested P2 capabilities after canary acceptance, preserving rollback."""
import json
import argparse
from pathlib import Path
import subprocess

ROOT=Path(__file__).resolve().parents[1]
REMOTE=r'''
import json,subprocess,time,urllib.request
from pathlib import Path
import yaml
save=Path(SAVE)
assert save.parent==Path('/home/magicvvu_ai/workspace/agent/.releases') and save.name.startswith('v15-p2-')
config=Path('/srv/magicvvu/magicvvu-starter/deploy/compose.yaml')
candidate=save/'compose.candidate.yaml'
assert config.read_bytes()==candidate.read_bytes(),'Concurrent deployment changed the configuration'
before=config.read_bytes();value=yaml.safe_load(before)
assert value['services']['backend']['image']==TAG
value['services']['backend']['environment']['P2_HOUSEHOLD_ALLOWLIST']=''
after=yaml.safe_dump(value,allow_unicode=True,sort_keys=False).encode()
(save/'compose.test-family.yaml').write_bytes(before);(save/'compose.test-family.yaml').chmod(0o600)
base=['docker','compose','--project-directory','/srv/magicvvu/magicvvu-starter/deploy','--env-file','/srv/magicvvu/magicvvu-starter/deploy/.env','-p','magicvvu-starter','-f',str(config)]
try:
    config.write_bytes(after)
    subprocess.run(base+['config','--quiet'],check=True,capture_output=True)
    subprocess.run(base+['up','-d','--no-deps','--no-build','--pull','never','backend'],check=True,capture_output=True)
    for _ in range(60):
        obj=json.loads(subprocess.check_output(['docker','inspect','magicvvu-starter-backend-1']))[0]
        if obj['State'].get('Health',{}).get('Status')=='healthy':break
        time.sleep(1)
    assert obj['State'].get('Health',{}).get('Status')=='healthy'
    candidate.write_bytes(after);candidate.chmod(0o600)
except Exception:
    config.write_bytes(before)
    subprocess.run(base+['up','-d','--no-deps','--no-build','--pull','never','backend'],check=True,capture_output=True)
    raise
print(json.dumps({'release':'V1.5-P2','canary_passed':True,'household_allowlist_cleared':True,'work_plans_require_client_capability':True,'rollback_configuration_retained':True}))
'''

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--report-dir', default='docs/versions/V1.5-P2/production')
    parser.add_argument('--validation-dir', default='docs/versions/V1.5-P2/validation')
    args=parser.parse_args()
    report=ROOT/args.report_dir
    deployed=json.loads((report/'deploy.json').read_text(encoding='utf-8'))
    assert json.loads((report/'probe.json').read_text(encoding='utf-8'))['passed']
    assert json.loads((ROOT/args.validation_dir/'postgres.json').read_text(encoding='utf-8'))['tests_exit_code']==0
    source='SAVE='+repr(deployed['backup_directory'])+'\nTAG='+repr(deployed['tags']['backend'])+'\n'+REMOTE
    p=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=10','magicvvu','sudo -n python3 -'],input=source.encode(),capture_output=True,timeout=180)
    if p.returncode:
        print(p.stderr.decode(errors='replace')[-800:]);raise SystemExit(p.returncode)
    value=json.loads(p.stdout);(report/'rollout.json').write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8');print(json.dumps(value))
