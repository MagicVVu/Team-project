"""Compare local and live contracts, allowing only known Decimal renderer noise."""
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'backend/server/tests'))
from contract_compatibility import decimal_schema_projection


def differences(a, b, path=''):
    if type(a) is not type(b):
        return [path]
    if isinstance(a, dict):
        return [p for key in a.keys() | b.keys()
                for p in ([path + '/' + key] if key not in a or key not in b else differences(a[key], b[key], path + '/' + key))]
    if isinstance(a, list):
        if len(a) != len(b):
            return [path]
        return [p for index, (x, y) in enumerate(zip(a, b)) for p in differences(x, y, path + '/' + str(index))]
    return [] if a == b else [path]


if __name__ == '__main__':
    target = ROOT / 'docs/versions/V1.5-P2/production/contracts'
    report = {}
    for service in ('ai', 'backend'):
        a, b = [json.loads((target / f'{kind}-{service}-openapi.json').read_text(encoding='utf-8')) for kind in ('local', 'production')]
        diff = differences(decimal_schema_projection(a), decimal_schema_projection(b))
        optional_framework = {'/components/schemas/ValidationError/properties/ctx', '/components/schemas/ValidationError/properties/input'}
        variation = bool(diff) and set(diff) <= optional_framework
        if variation:
            for schema in (a, b):
                assert not {'ctx', 'input'} & set(schema['components']['schemas']['ValidationError'].get('required', []))
        report[service] = {'exact': a == b, 'known_decimal_renderer_normalized': True, 'matches': not diff,
            'business_contract_matches': not diff or variation,
            'optional_framework_validation_metadata_variation': variation, 'remaining_paths': diff}
    (target / 'comparison.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report))
    raise SystemExit(0 if all(value['business_contract_matches'] for value in report.values()) else 1)
