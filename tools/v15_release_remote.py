"""Remote V1.5 release worker, invoked by v15_release.py over SSH stdin."""
import ast
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tarfile
import tempfile
import time
import urllib.request
import yaml

ROOT = Path('/home/magicvvu_ai/workspace/agent')
BASE = Path('/srv/magicvvu/magicvvu-starter/deploy')
CONFIG = BASE/'compose.yaml'
NAMES = {s:'magicvvu-starter-'+s+'-1' for s in ('agent','backend','db')}
RELEASE = PAYLOAD.get('release', 'V1.5')
API_VERSION = {'V1.5': '1.5.0', 'V1.5-P1': '1.5.1', 'V1.5-P2': '1.5.2', 'V1.5-P3': '1.5.3', 'V1.5-P4': '1.5.4'}[RELEASE]
MEDIA_RELEASES = {'V1.5-P3', 'V1.5-P4'}
WORK_PLAN_RELEASES = {'V1.5-P2', *MEDIA_RELEASES}
FILES = {s:{p:base64.b64decode(v) for p,v in paths.items()} for s,paths in PAYLOAD['files'].items()}
HASHES = {s:{p:hashlib.sha256(v).hexdigest() for p,v in paths.items()} for s,paths in FILES.items()}
SIG = hashlib.sha256(json.dumps(HASHES,sort_keys=True).encode()).hexdigest()[:12]
SAVE = ROOT/'.releases'/(RELEASE.lower().replace('.', '')+('-20261207-' if RELEASE=='V1.5-P4' else '-20261205-' if RELEASE=='V1.5-P3' else '-20261130-' if RELEASE=='V1.5-P2' else '-20261128-')+SIG)
TAGS = {s:'magicvvu/'+s+':'+RELEASE.lower()+'-'+SIG for s in FILES}


def run(args, data=None, timeout=120):
    result = subprocess.run(args,input=data,capture_output=True,timeout=timeout)
    if result.returncode:
        if SAVE.is_dir():
            private('last-error.log',result.stdout+result.stderr)
        raise RuntimeError('Release command failed: '+args[0]+'; see private backup diagnostics')
    return result.stdout


def private(name, value):
    SAVE.mkdir(parents=True,exist_ok=True,mode=0o700)
    path=SAVE/name
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(value if isinstance(value,bytes) else json.dumps(value,indent=2).encode())
    path.chmod(0o600)


def inspect(service):
    return json.loads(run(['docker','inspect',NAMES[service]]))[0]


def projection(service):
    obj=inspect(service)
    return {'image':obj['Config']['Image'],'id':obj['Id'],'image_id':obj['Image'],
            'health':obj['State'].get('Health',{}).get('Status')}


def compose(args):
    return ['docker','compose','--project-directory',str(BASE),'--env-file',str(BASE/'.env'),
            '-p','magicvvu-starter','-f',str(CONFIG),*args]


def db_command(program, args=(), data=None, timeout=120):
    command='exec '+program+' -U "$POSTGRES_USER" '+ ' '.join(args)
    return run(['docker','exec','-i',NAMES['db'],'sh','-c',command],data,timeout)


def sql(query, database='"$POSTGRES_DB"'):
    return db_command('psql',['-X','-q','-v','ON_ERROR_STOP=1','-At','-d',database],query.encode()).decode().strip()


def revision():
    return sql('SELECT version_num FROM alembic_version;')


def counts(database='"$POSTGRES_DB"'):
    tables=('users','households','inventory_items','shopping_list_items','ai_tasks','ai_conversation_turns')
    if RELEASE in WORK_PLAN_RELEASES:
        tables += ('assistant_work_plans','assistant_work_steps','assistant_work_operations')
    if RELEASE in MEDIA_RELEASES: tables += ('media_recognitions',)
    return {t:int(sql('SELECT count(*) FROM '+t+';',database)) if sql("SELECT to_regclass('public."+t+"');",database) else 0 for t in tables}


def sources():
    result={}
    for service, paths in FILES.items():
        code='''import base64,json,pathlib
root=pathlib.Path(ROOT)
print(json.dumps({p:base64.b64encode((root/p).read_bytes()).decode() if (root/p).is_file() else None for p in PATHS}))'''
        code='ROOT='+repr('/app/agent' if service=='agent' else '/app')+'\nPATHS='+repr(list(paths))+'\n'+code
        result[service]=json.loads(run(['docker','exec',NAMES[service],'python','-B','-c',code]))
    return result


def audit():
    return {'release':RELEASE,'containers':{s:projection(s) for s in NAMES},'schema_revision':revision(),
            'compose_sha256':hashlib.sha256(CONFIG.read_bytes()).hexdigest(),'raw_sources':sources()}


def prepare():
    if (SAVE/'prepared.json').exists():
        prepared = json.loads((SAVE/'prepared.json').read_text())
        unchanged = CONFIG.read_bytes() == (SAVE/'compose.before.yaml').read_bytes() and all(
            inspect(service)['Id'] == json.loads((SAVE/(service+'.before.json')).read_text())['Id'] for service in FILES)
        if unchanged or (SAVE/'deployed.json').exists():
            return prepared
        private('superseded-preflight.json', prepared)
        private('superseded-compose.before.yaml', (SAVE/'compose.before.yaml').read_bytes())
    private('compose.before.yaml',CONFIG.read_bytes())
    for service in ('agent','backend'):
        private(service+'.before.json',inspect(service))
    private('db.before.json',projection('db'))
    private('sources.before.json',sources())
    for service, paths in FILES.items():
        for path, raw in paths.items():
            if path.endswith('.py'): ast.parse(raw.decode('utf-8-sig'))
        original=inspect(service)
        image=original['Config']['Image']
        assert json.loads(run(['docker','image','inspect',image]))[0]['Id']==original['Image']
        recipe='FROM '+image+'\nLABEL magicvvu.release="'+RELEASE+'" magicvvu.source="'+SIG+'"\nCOPY source/ '+('/app/agent/' if service=='agent' else '/app/')+'\n'
        if RELEASE in MEDIA_RELEASES and service=='backend':
            recipe+='USER root\nRUN python -m pip install --no-cache-dir --index-url https://mirrors.aliyun.com/pypi/simple/ Pillow==12.0.0\nUSER 10001:10001\n'
        stream=io.BytesIO()
        with tarfile.open(fileobj=stream,mode='w') as tar:
            for name,raw in [('Dockerfile',recipe.encode()),*[('source/'+p,v) for p,v in paths.items()]]:
                info=tarfile.TarInfo(name);info.size=len(raw);info.mode=0o644
                tar.addfile(info,io.BytesIO(raw))
        run(['docker','build','--pull=false',*(['--network=none'] if RELEASE not in MEDIA_RELEASES or service!='backend' else []),'-t',TAGS[service],'-'],stream.getvalue(),300)
        if service=='agent':
            code="from conversation.autonomous.app import create_app;from conversation.engines import RuleEngine;from fastapi.testclient import TestClient;from unittest.mock import Mock;c=TestClient(create_app(engine=RuleEngine(),reader=Mock()));h=c.get('/health').json();assert h['maintenance_release']=='V1.5';assert h['v15_advice'];assert '/agent/v15/knowledge' in c.get('/openapi.json').json()['paths'];print('ok')"
        else:
            code="from app.main import app;from sqlalchemy.orm import configure_mappers;configure_mappers();assert app.version=='1.5.0';assert any('purchase-suggestions' in p for p in app.openapi()['paths']);print('ok')"
        code=code.replace("'V1.5'",repr(RELEASE)).replace("'1.5.0'",repr(API_VERSION))
        run(['docker','run','--rm','--network','none','-e','DB_PASSWORD=synthetic-release-preflight',
            '-e','AI_SERVICE_TOKEN=synthetic-release-preflight','-e','P3_ENGINE=rules','-e','V15_ADVICE_ENABLED=true','-e','JEV_MODE=off',
            '--entrypoint','python',TAGS[service],'-B','-c',code])
    result={'release':RELEASE,'stage':'prepared','source_sha256':SIG,'tags':TAGS,
            'backup_directory':str(SAVE),'schema_before':revision(),'source_files':{s:len(p) for s,p in FILES.items()}}
    private('prepared.json',result)
    return result


def fetch(service,path):
    obj=inspect(service)
    ip=next(iter(obj['NetworkSettings']['Networks'].values()))['IPAddress']
    url='http://'+ip+(':8767' if service=='agent' else ':8000')+path
    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(url,timeout=10) as response:
        return json.load(response)


def healthy():
    for _ in range(60):
        if all(projection(s)['health']=='healthy' for s in ('agent','backend')): return
        time.sleep(1)
    raise RuntimeError('Candidate services did not become healthy')


def backup_restore():
    dump=db_command('pg_dump',['-d','"$POSTGRES_DB"','-Fc'])
    private('database-before.dump',dump)
    database='v15_restore_'+SIG
    db_command('createdb',[database])
    try:
        db_command('pg_restore',['-d',database,'--exit-on-error'],dump)
        before=counts()
        assert before==counts(database),'Backup restoration count mismatch'
        private('counts.before.json',before)
        return {'restore_checked':True,'tables_checked':len(before),'backup_bytes':len(dump)}
    finally:
        db_command('dropdb',[database])


def verify():
    healthy()
    agent=fetch('agent','/health')
    backend=fetch('backend','/api/v1/health')
    assert agent['maintenance_release']==RELEASE and backend['maintenance_release']==RELEASE
    assert backend['version']==API_VERSION
    if RELEASE in {'V1.5-P1', *WORK_PLAN_RELEASES}:
        assert agent['release_version']==RELEASE and agent['version']==API_VERSION
    assert fetch('backend','/api/v1/ready')['status']=='ready'
    assert revision()==('20261205_0017' if RELEASE in MEDIA_RELEASES else '20261130_0016' if RELEASE=='V1.5-P2' else '20261128_0015')
    assert projection('db')['id']==json.loads((SAVE/'db.before.json').read_text())['id']
    migration_check=json.loads((SAVE/'migration-check.json').read_text())
    assert migration_check['business_counts_preserved'],'Migration altered existing business row counts'
    for service in ('agent','backend'):
        original=json.loads((SAVE/(service+'.before.json')).read_text())
        current=inspect(service)
        assert current['Mounts']==original['Mounts'],'Runtime mounts changed'
        for setting in ('PortBindings','ReadonlyRootfs','CapDrop','SecurityOpt','RestartPolicy','Memory','NanoCpus','PidsLimit'):
            assert current['HostConfig'].get(setting)==original['HostConfig'].get(setting),'Runtime policy changed'
        old_env=dict(value.split('=',1) for value in original['Config']['Env'])
        new_env=dict(value.split('=',1) for value in current['Config']['Env'])
        changes={key for key in old_env.keys()|new_env.keys() if old_env.get(key)!=new_env.get(key)}
        assert changes <= {'V15_ADVICE_ENABLED','V15_REMINDERS_ENABLED','V15_PROCUREMENT_ENABLED','V15_JEV_NODES','JEV_MODE','TYPESAFE_API_KEY','P2_DIALOGUE_ENABLED','P2_WORK_PLANS_ENABLED','P2_INLINE_CONFIRMATION_ENABLED','P2_HOUSEHOLD_ALLOWLIST','P3_PHOTO_ENABLED','P3_VOICE_ENABLED','P3_CLOUD_CONFIGURED','P3_HOUSEHOLD_ALLOWLIST','DASHSCOPE_API_KEY','BAILIAN_BASE_URL','BAILIAN_VISION_MODEL','BAILIAN_ASR_MODEL'},'Unrelated runtime environment changed'
    cap=json.loads(run(['docker','exec',NAMES['backend'],'python','-B','-c',
        'import json;from app.routers.draft_execution import capabilities;print(json.dumps(capabilities(identity=None)))']))
    assert cap['maintenance_release']==RELEASE and cap['v15_advice'] and cap['v15_reminders']
    current=sources()
    assert all(hashlib.sha256(base64.b64decode(current[s][p])).hexdigest()==value
               for s,paths in HASHES.items() for p,value in paths.items()),'Runtime source fingerprint mismatch'
    result={'release':RELEASE,'stage':'verified','source_sha256':SIG,'tags':TAGS,'schema_revision':revision(),
            'containers':{s:projection(s) for s in NAMES},'agent_health':agent,'backend_health':backend,
            'database_ready':True,'business_counts_preserved':True,'runtime_hashes_verified':True,
            'backend_capabilities':cap,'private_runtime_configuration_preserved':True,
            'backup_directory':str(SAVE),'procurement_requires_reviewed_policy':True}
    private('verified.json',result)
    return result


def rollback():
    allowed={(SAVE/'compose.before.yaml').read_bytes()}
    if (SAVE/'compose.compat.yaml').exists(): allowed.add((SAVE/'compose.compat.yaml').read_bytes())
    if (SAVE/'compose.candidate.yaml').exists(): allowed.add((SAVE/'compose.candidate.yaml').read_bytes())
    assert CONFIG.read_bytes() in allowed,'Concurrent Compose change prevents automatic rollback'
    for name in PAYLOAD['units']:
        previous=SAVE/'units-before'/name
        target=Path('/etc/systemd/system')/name
        if previous.is_file():
            target.write_bytes(previous.read_bytes())
        elif target.is_file():
            if name.endswith('.timer'): run(['systemctl','disable','--now',name])
            target.unlink()
    run(['systemctl','daemon-reload'])
    before=(SAVE/'compose.before.yaml').read_bytes()
    CONFIG.write_bytes(before)
    run(compose(['up','-d','--no-deps','--no-build','--pull','never','agent','backend']),timeout=180)
    healthy()
    return {'release':RELEASE,'stage':'rolled_back','schema_retained':revision(),'previous_images_restored':True}


def capture():
    backend=json.loads(run(['docker','exec',NAMES['backend'],'python','-B','-c',
                           'import json;from app.main import app;print(json.dumps(app.openapi()))']))
    return {'release':RELEASE,'stage':'captured','apis':{'ai':fetch('agent','/openapi.json'),'backend':backend}}


def deploy():
    prepared=json.loads((SAVE/'prepared.json').read_text())
    allowed_revisions={'20261122_0013', '20261128_0015', '20261130_0016'} | ({'20261205_0017'} if RELEASE in MEDIA_RELEASES else set())
    assert prepared['schema_before'] in allowed_revisions,'Unexpected live migration version'
    assert CONFIG.read_bytes()==(SAVE/'compose.before.yaml').read_bytes(),'Concurrent Compose modification'
    for s in ('agent','backend'):
        assert inspect(s)['Id']==json.loads((SAVE/(s+'.before.json')).read_text())['Id'],'Concurrent container replacement'
    run(compose(['stop','--timeout','80','backend']),timeout=120)
    try:
        assert int(sql("SELECT count(*) FROM ai_tasks WHERE status='processing' AND lease_until>CURRENT_TIMESTAMP;"))==0
        assert int(sql("SELECT count(*) FROM ai_conversation_bindings WHERE processing_nonce IS NOT NULL AND lease_until>CURRENT_TIMESTAMP;"))==0
        backup=backup_restore()
        original=yaml.safe_load((SAVE/'compose.before.yaml').read_bytes())
        config=yaml.safe_load((SAVE/'compose.before.yaml').read_bytes())
        for service in ('agent','backend'):
            config['services'][service]['image']=TAGS[service]
            environment=config['services'][service].setdefault('environment',{})
            assert isinstance(environment,dict),'Unsupported Compose environment format'
            environment['V15_ADVICE_ENABLED']='true'
            if service=='backend':
                environment['V15_REMINDERS_ENABLED']='true'
                environment['V15_PROCUREMENT_ENABLED']='true'
                if RELEASE in MEDIA_RELEASES:
                    environment.update(P3_PHOTO_ENABLED='true',P3_VOICE_ENABLED='true',P3_CLOUD_CONFIGURED='true',P3_HOUSEHOLD_ALLOWLIST=PAYLOAD.get('p2_households',''))
                if RELEASE in WORK_PLAN_RELEASES:
                    environment.update(P2_DIALOGUE_ENABLED='true', P2_WORK_PLANS_ENABLED='true', P2_INLINE_CONFIRMATION_ENABLED='true', P2_HOUSEHOLD_ALLOWLIST=PAYLOAD.get('p2_households',''))
            else:
                if RELEASE not in MEDIA_RELEASES: environment['V15_JEV_NODES']=''
                else:
                    environment.update(JEV_MODE='assist', V15_JEV_NODES='risk_priority,reminder_decision,purchase_decision,knowledge_relevance')
                    if (BASE/'.env.jev').is_file():
                        env_files=config['services'][service].get('env_file',[])
                        if isinstance(env_files,str): env_files=[env_files]
                        config['services'][service]['env_file']=list(dict.fromkeys([*env_files,str(BASE/'.env.jev')]))
                    secret=BASE/'.env.p3.media'
                    if secret.is_file():
                        media_values=dict(line.split('=',1) for line in secret.read_text().splitlines() if '=' in line)
                        assert set(media_values)=={'DASHSCOPE_API_KEY','BAILIAN_BASE_URL','BAILIAN_VISION_MODEL','BAILIAN_ASR_MODEL'}
                        environment.update(media_values)
        private('compose.candidate.yaml',yaml.safe_dump(config,allow_unicode=True,sort_keys=False).encode())
        CONFIG.write_bytes((SAVE/'compose.candidate.yaml').read_bytes())
        run(compose(['config','--quiet']))
        # Migration runs in a one-off backend with the existing private DB environment/network.
        run(compose(['run','--rm','--no-deps','--entrypoint','python','backend','-m','alembic','upgrade','head']),timeout=120)
        assert counts()==json.loads((SAVE/'counts.before.json').read_text()),'Migration altered existing business row counts'
        private('migration-check.json',{'business_counts_preserved':True,'schema_revision':revision()})
        for service,files in FILES.items():
            destination=ROOT if service=='agent' else ROOT/'backend_adapters'/('v15-'+SIG)
            for path,raw in files.items():
                target=destination/path
                assert target.resolve().is_relative_to(ROOT.resolve()) and not target.is_symlink()
                missing=[]
                parent=target.parent
                while not parent.exists():
                    missing.append(parent)
                    parent=parent.parent
                target.parent.mkdir(parents=True,exist_ok=True)
                for parent in missing: os.chown(parent,ROOT.stat().st_uid,ROOT.stat().st_gid)
                if target.is_file(): private('workspace-before/'+service+'/'+path,target.read_bytes())
                target.write_bytes(raw)
                os.chown(target,ROOT.stat().st_uid,ROOT.stat().st_gid)
        if RELEASE in WORK_PLAN_RELEASES:
            import copy
            compat = copy.deepcopy(config)
            compat['services']['backend']['environment'].update(P2_DIALOGUE_ENABLED='false', P2_WORK_PLANS_ENABLED='false', P2_INLINE_CONFIRMATION_ENABLED='false')
            private('compose.compat.yaml',yaml.safe_dump(compat,allow_unicode=True,sort_keys=False).encode())
            CONFIG.write_bytes((SAVE/'compose.compat.yaml').read_bytes())
            run(compose(['up','-d','--no-deps','--no-build','--pull','never','backend']),timeout=180)
            for _ in range(60):
                if projection('backend')['health']=='healthy': break
                time.sleep(1)
            assert projection('backend')['health']=='healthy'
            run(compose(['up','-d','--no-deps','--no-build','--pull','never','agent']),timeout=180)
            healthy()
            CONFIG.write_bytes((SAVE/'compose.candidate.yaml').read_bytes())
            run(compose(['up','-d','--no-deps','--no-build','--pull','never','backend']),timeout=180)
        else:
            run(compose(['up','-d','--no-deps','--no-build','--pull','never','agent','backend']),timeout=180)
        result=verify()
        # Refresh official reference observations in the persistent runtime cache.
        if RELEASE not in WORK_PLAN_RELEASES:
            refresh=subprocess.run(compose(['exec','-T','agent','python','-m','conversation.v15.knowledge']),capture_output=True,timeout=130)
            private('knowledge-refresh.log',refresh.stdout+refresh.stderr)
            result['knowledge_refresh_all_sources']=refresh.returncode==0
        else:
            result['knowledge_cache_preserved']=True
        for name,encoded in PAYLOAD['units'].items():
            target=Path('/etc/systemd/system')/name
            if target.is_file(): private('units-before/'+name,target.read_bytes())
            target.write_bytes(base64.b64decode(encoded));target.chmod(0o644)
        run(['systemctl','daemon-reload'])
        run(['systemctl','enable','--now','magicvvu-reminders.timer','magicvvu-knowledge-refresh.timer'])
        result.update(stage='deployed',backup=backup,timers_enabled=True)
        private('deployed.json',result)
        return result
    except Exception:
        rollback()
        raise


print(json.dumps({'audit':audit,'prepare':prepare,'deploy':deploy,'verify':verify,'capture':capture,'rollback':rollback}[STAGE]()))
