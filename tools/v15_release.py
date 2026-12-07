"""Explicit V1.5 release phases using runtime overlays and private remote backups."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
CACHE = ROOT / '.cache/v15-release'
REPORT = ROOT / 'docs/versions/V1.5/production'
sys.path.insert(0, str(ROOT / 'agent'))
from integration.source_manifest import manifest

BACKEND_RUNTIME_PATHS = (
    'alembic/versions/20261205_0017_media_recognitions.py', 'app/media_models.py',
    'app/routers/media.py', 'app/services/media.py', 'app/media_schemas.py', 'requirements.txt',
    'alembic/versions/20261130_0016_assistant_work_plans.py',
    'app/work_plan_models.py', 'app/routers/work_plans.py', 'app/services/work_plans.py',
    'app/services/p2_flags.py', 'app/memory_schemas.py',
    'app/execution_schemas.py',
    'alembic/versions/20261128_0014_household_reminders.py',
    'alembic/versions/20261128_0015_purchase_suggestions.py',
    'app/main.py', 'app/models.py', 'app/purchase_suggestion_models.py', 'app/dialogue_schemas.py',
    'app/reminder_models.py', 'app/reminder_schemas.py', 'app/reminder_worker.py',
    'app/routers/draft_execution.py', 'app/routers/inventory.py', 'app/routers/products.py',
    'app/routers/reminders.py', 'app/routers/shopping.py', 'app/routers/v15_advice.py',
    'app/services/autonomous.py', 'app/services/butler.py', 'app/services/draft_execution.py', 'app/services/inventory_cleanup.py',
    'app/services/planning_facts.py', 'app/services/product_grouping.py', 'app/services/purchase_suggestions.py',
    'app/services/reminders.py', 'app/services/session_memory.py', 'app/services/shopping.py',
    'app/services/v15_flags.py', 'app/shopping_schemas.py', 'app/v15_schemas.py',
)


def invoke(stage, report_dir=None, read_only_audit=False, release='V1.5', p2_households=''):
    report = ROOT / report_dir if report_dir else REPORT
    files = {'agent': {p: base64.b64encode((ROOT/'agent'/p).read_bytes()).decode()
                       for p in manifest()['files'] if not p.startswith('Dockerfile')},
             'backend': {p: base64.b64encode((ROOT/'backend/server'/p).read_bytes()).decode() for p in BACKEND_RUNTIME_PATHS}}
    units = {p.name: base64.b64encode(p.read_bytes()).decode() for p in (ROOT/'deploy/v15').glob('*.service')}
    units.update({p.name: base64.b64encode(p.read_bytes()).decode() for p in (ROOT/'deploy/v15').glob('*.timer')})
    payload = {'files': files, 'units': units, 'release': release, 'p2_households': p2_households}
    source = 'PAYLOAD = ' + repr(payload) + '\nSTAGE = ' + repr(stage) + '\n'
    source += (ROOT/'tools/v15_release_remote.py').read_text(encoding='utf-8')
    proc = subprocess.run(['ssh', '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', 'magicvvu',
                           'sudo -n /usr/bin/python3 -'], input=source.encode(), capture_output=True, timeout=900)
    if proc.returncode:
        print(proc.stderr.decode(errors='replace')[-4500:])
        print(proc.stdout.decode(errors='replace')[-1500:])
        raise SystemExit(proc.returncode)
    result = json.loads(proc.stdout)
    if stage == 'capture':
        folder = report/'contracts' if report_dir else ROOT/'docs/versions/V1.5/contracts'
        folder.mkdir(parents=True, exist_ok=True)
        for service, api in result.pop('apis').items():
            (folder/('production-'+service+'-openapi.json')).write_text(
                json.dumps(api,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    CACHE.mkdir(parents=True, exist_ok=True)
    if stage == 'audit':
        raw = result.pop('raw_sources')
        reconciled = []
        conflicts = []
        for service, paths in ({} if read_only_audit else raw).items():
            prefix = 'agent/' if service == 'agent' else 'backend/server/'
            for path, encoded in paths.items():
                if encoded is None:
                    continue
                remote = base64.b64decode(encoded).replace(b'\r\n', b'\n')
                local = (ROOT/prefix/path).read_bytes().replace(b'\r\n', b'\n')
                if remote == local:
                    continue
                base = subprocess.run(['git', 'show', 'HEAD:'+prefix+path], cwd=ROOT, capture_output=True)
                if base.returncode == 0 and remote == base.stdout.replace(b'\r\n', b'\n'):
                    continue
                if base.returncode:
                    conflicts.append(prefix+path)
                    continue
                folder = CACHE/service/Path(path).parent
                folder.mkdir(parents=True, exist_ok=True)
                paths3 = [folder/(Path(path).name+'.'+name) for name in ('local','base','remote')]
                for target, content in zip(paths3, (local, base.stdout.replace(b'\r\n',b'\n'), remote)):
                    target.write_bytes(content)
                merge = subprocess.run(['git','merge-file','-p',*[str(p) for p in paths3]], capture_output=True)
                if merge.returncode:
                    conflicts.append(prefix+path)
                else:
                    (ROOT/prefix/path).write_bytes(merge.stdout)
                    reconciled.append(prefix+path)
        result.update(reconciled_files=reconciled, unresolved_files=conflicts)
        if read_only_audit:
            result['runtime_source_hashes'] = {service: {path: hashlib.sha256(base64.b64decode(value)).hexdigest() if value else None
                for path, value in paths.items()} for service, paths in raw.items()}
    report.mkdir(parents=True, exist_ok=True)
    (report/(stage+'.json')).write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('stage', choices=['audit','prepare','deploy','verify','capture','rollback'])
    parser.add_argument('--report-dir')
    parser.add_argument('--read-only-audit', action='store_true')
    parser.add_argument('--release', choices=['V1.5', 'V1.5-P1', 'V1.5-P2', 'V1.5-P3', 'V1.5-P4'], default='V1.5')
    parser.add_argument('--p2-households', default='')
    args = parser.parse_args()
    invoke(args.stage, args.report_dir, args.read_only_audit, args.release, args.p2_households)
