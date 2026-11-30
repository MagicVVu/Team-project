"""Export P2 contracts from local code without connecting to a database."""
import hashlib
import json
import os
from pathlib import Path
import sys
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / 'docs/versions/V1.5-P2/production/contracts'


def write(name, value):
    (TARGET / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def main():
    TARGET.mkdir(parents=True, exist_ok=True)
    sys.path.insert(0, str(ROOT / 'agent'))
    from conversation.autonomous.app import create_app
    from conversation.autonomous.schemas import RunRequest, RunResponse, Decision
    from integration.source_manifest import manifest
    with patch.dict(os.environ, {'AI_SERVICE_TOKEN': 'local-contract-only', 'P3_ENGINE': 'rules', 'V15_ADVICE_ENABLED': 'true', 'JEV_MODE': 'off'}):
        write('local-ai-openapi.json', create_app(reader=object()).openapi())
    sys.path.insert(0, str(ROOT / 'backend/server'))
    from sqlalchemy import create_engine
    with patch.dict(os.environ, {'DB_PASSWORD': 'local-contract-only'}), patch('sqlalchemy.create_engine', return_value=create_engine('sqlite://')):
        from app.main import app
        from app.memory_schemas import Message, Response, Page, Recovery
        from app.routers.work_plans import Control
        from app.execution_schemas import ExecutionPreview
    write('local-backend-openapi.json', app.openapi())
    for name, model in {'run-request': RunRequest, 'run-response': RunResponse, 'decision': Decision,
                        'message': Message, 'response': Response, 'page': Page, 'recovery': Recovery,
                        'work-control': Control, 'execution-preview': ExecutionPreview}.items():
        write(name + '.schema.json', model.model_json_schema())
    write('source-manifest.json', manifest())
    write('manifest.json', {'release': 'V1.5-P2', 'version': '1.5.2', 'database_connected': False,
        'files': {p.name: hashlib.sha256(p.read_bytes()).hexdigest()
                  for p in sorted(TARGET.glob('*.json')) if p.name != 'manifest.json'}})
    print(json.dumps({'exported': True, 'database_connected': False}))


if __name__ == '__main__':
    main()
