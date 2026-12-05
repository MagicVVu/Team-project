"""Validate real, reviewed media and score results without inventing acceptance data.

Manifest rows: id, kind(image/audio), path(relative to manifest), sha256,
human_verified, capture_kind(real_photo/real_recording), locale, expected.
Results are JSONL: id, items[{name}], transcript, slots, elapsed_ms, fabricated_expiry.
"""
import argparse,hashlib,json,re
from pathlib import Path


def edit_distance(a,b):
    previous=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        row=[i]
        for j,y in enumerate(b,1):row.append(min(row[-1]+1,previous[j]+1,previous[j-1]+(x!=y)))
        previous=row
    return previous[-1]


def validate(path):
    rows=json.loads(path.read_text(encoding='utf-8'))
    assert isinstance(rows,list)
    ids=set()
    for row in rows:
        assert row['id'] not in ids;ids.add(row['id'])
        assert row.get('human_verified') is True
        assert row.get('capture_kind')=={'image':'real_photo','audio':'real_recording'}[row['kind']]
        file=(path.parent/row['path']).resolve()
        assert file.is_relative_to(path.parent.resolve()) and file.is_file()
        assert hashlib.sha256(file.read_bytes()).hexdigest()==row['sha256']
        assert row['locale'] in {'zh-CN','en','mixed'} and isinstance(row['expected'],dict)
    assert sum(r['kind']=='image' for r in rows)>=160,'Need 160 real, human-reviewed photos'
    assert sum(r['kind']=='audio' for r in rows)>=120,'Need 120 real, human-reviewed recordings'
    audio=[r for r in rows if r['kind']=='audio']
    assert len({r['speaker_id'] for r in audio})>=3,'Need at least 3 speakers'
    assert len({r['device_id'] for r in audio})>=2,'Need at least 2 recording devices'
    assert all(any(r['locale']==locale for r in audio) for locale in ['zh-CN','en','mixed'])
    return rows


def score(rows,results):
    predicted={r['id']:r for r in results}
    assert len(predicted)==len(results) and {r['id'] for r in rows}<=predicted.keys()
    single=[];multi_found=multi_total=0;slots=[];errors={};latencies={};fabricated=0
    for row in rows:
        actual=predicted[row['id']];expected=row['expected'];kind=row['kind']
        fabricated+=int(actual.get('fabricated_expiry',False))
        latencies.setdefault(kind,[]).append(float(actual['elapsed_ms']))
        if kind=='image':
            names=[str(x['name']).strip().casefold() for x in actual.get('items',[])]
            targets=[[str(n).strip().casefold() for n in item['accepted_names']] for item in expected['items']]
            if len(targets)==1:single.append(bool(names) and names[0] in targets[0])
            else:
                available=names.copy()
                for target in targets:
                    found=next((name for name in available if name in target),None)
                    multi_total+=1
                    if found:multi_found+=1;available.remove(found)
        else:
            reference=expected['transcript'];text=actual.get('transcript','')
            tokens=lambda s: list(re.sub(r'\s+','',s)) if row['locale']=='zh-CN' else s.casefold().split()
            a,b=tokens(reference),tokens(text)
            bucket=errors.setdefault(row['locale'],[0,0]);bucket[0]+=edit_distance(a,b);bucket[1]+=len(a)
            for key,value in expected.get('slots',{}).items():slots.append(actual.get('slots',{}).get(key)==value)
    percentile=lambda values:sorted(values)[max(0,__import__('math').ceil(len(values)*.95)-1)]
    summary={'single_item_name_accuracy':sum(single)/len(single) if single else None,
        'multi_item_recall':multi_found/multi_total if multi_total else None,
        'critical_slot_accuracy':sum(slots)/len(slots) if slots else None,
        'transcription_error_rates':{k:v[0]/max(1,v[1]) for k,v in errors.items()},
        'p95_ms':{k:percentile(v) for k,v in latencies.items()},'fabricated_expiry':fabricated,
        'real_samples':len(rows)}
    summary['accuracy_passed']=bool(summary['single_item_name_accuracy'] is not None and summary['single_item_name_accuracy']>=.9
        and summary['multi_item_recall'] is not None and summary['multi_item_recall']>=.85
        and summary['critical_slot_accuracy'] is not None and summary['critical_slot_accuracy']>=.95 and fabricated==0)
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('manifest',type=Path);parser.add_argument('--results',type=Path)
    args=parser.parse_args()
    rows=validate(args.manifest)
    print(json.dumps(score(rows,[json.loads(x) for x in args.results.read_text(encoding='utf-8').splitlines() if x.strip()]) if args.results else {'corpus_valid':True,'samples':len(rows),'benchmark_run':False},ensure_ascii=False,indent=2))
