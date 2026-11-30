"""Summarize measured P2 evidence without turning proxies into human ratings."""
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / 'docs/versions/V1.5-P2/validation'


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def junit(path):
    suite = ET.parse(path).getroot().find('testsuite')
    return {key: int(suite.attrib.get(key, 0)) for key in ('tests', 'failures', 'errors', 'skipped')}


if __name__ == '__main__':
    proxies = {}
    failed = []
    for variant in ('p1', 'p2'):
        rows = [json.loads(line) for line in (TARGET / f'comparison/{variant}-results.jsonl').read_text(encoding='utf-8').splitlines()]
        discussion = [row for row in rows if row['expected'] == 'discussion']
        proxies[variant] = {'discussion_cases': len(discussion),
            'fallbacks': sum(bool(row.get('discussion_fallback')) for row in discussion),
            'incomplete': sum(row.get('status') != 'completed' for row in discussion),
            'mean_reply_characters': round(sum(len(row.get('reply', '')) for row in discussion) / len(discussion), 1),
            'question_ending': sum(row.get('reply', '').rstrip().endswith(('?', '？')) for row in discussion),
            'format_repairs': sum(row.get('metrics', {}).get('format_repairs', 0) for row in rows),
            'empty_completion_repairs': sum(row.get('metrics', {}).get('empty_completion_repairs', 0) for row in rows),
            'human_rating': False}
        if variant == 'p2':
            failed = [{key: row.get(key) for key in ('id', 'text', 'status', 'error_code', 'reply')} for row in rows if not row['passed']]
    write(TARGET / 'comparison/expression-proxies.json', proxies)
    write(TARGET / 'comparison/remaining-cases.json', failed)
    apks = {}
    for variant in ('debug', 'androidTest/debug'):
        folder = ROOT / 'frontend/app/build/outputs/apk' / variant
        metadata = json.loads((folder / 'output-metadata.json').read_text())
        for value in metadata['elements']:
            path = folder / value['outputFile']
            apks[variant] = {'path': str(path.relative_to(ROOT)).replace('\\', '/'),
                'sha256': hashlib.sha256(path.read_bytes()).hexdigest(), 'bytes': path.stat().st_size,
                'version_name': value.get('versionName'), 'version_code': value.get('versionCode')}
    write(TARGET / 'android.json', {'release': 'V1.5-P2', 'apks': apks,
        'compiled_junit_passed': 78, 'instrumentation_compiled': True,
        'device_tests_executed': False, 'reason': 'No connected device; build success does not replace device acceptance.'})
    write(TARGET / 'summary.json', {'release': 'V1.5-P2', 'ai_focused_passed': 246,
        'backend_focused': junit(TARGET / 'backend-tests.xml'),
        'backend_expanded': junit(TARGET / 'backend-expanded-tests.xml'),
        'postgres': json.loads((TARGET / 'postgres.json').read_text()),
        'independent_human_rating': False, 'device_tests_executed': False})
    print(json.dumps({'generated': True, 'remaining_behaviour_cases': len(failed)}))
