"""Prove that the evaluated AI and final release have the same runtime sources."""
import json
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'agent'))
from integration.source_manifest import manifest

if __name__ == '__main__':
    folder = ROOT / 'docs/versions/V1.5-P2'
    comparison = json.loads((folder / 'validation/comparison/comparison.json').read_text())
    prepared = json.loads((folder / 'production/prepare.json').read_text())
    images = [comparison['candidate'], prepared['tags']['agent']]
    paths = [p for p in manifest()['files'] if not p.startswith('Dockerfile')]
    code = "import hashlib,json;from pathlib import Path;paths=" + repr(paths) + ";print(json.dumps({p:hashlib.sha256((Path('/app/agent')/p).read_bytes()).hexdigest() for p in paths},sort_keys=True))"
    remote = ('import subprocess,json\nimages=' + repr(images) + '\ncode=' + repr(code) + '\n'
              'values=[json.loads(subprocess.check_output(["docker","run","--rm","--network","none","--entrypoint","python",image,"-B","-c",code])) for image in images]\n'
              'assert values[0]==values[1],"AI runtime differs"\n'
              'print(json.dumps({"images":images,"runtime_files_compared":len(values[0]),"runtime_sources_identical":True}))\n')
    result = subprocess.run(['ssh', '-o', 'BatchMode=yes', 'magicvvu', 'sudo -n python3 -'], input=remote.encode(), capture_output=True, timeout=90)
    if result.returncode:
        raise SystemExit('AI identity verification failed')
    report = json.loads(result.stdout)
    (folder / 'validation/comparison/source-equivalence.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report))
