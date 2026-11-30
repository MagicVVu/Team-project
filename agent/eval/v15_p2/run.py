"""Same-model P1/P2 behavioural comparison over synthetic facts and user requests."""
import argparse
import asyncio
import json
import math
import os
from decimal import Decimal
from pathlib import Path
import sys

sys.path.insert(0,str(Path(__file__).resolve().parents[2]))
from eval.v15_p2.cases import CASES
from eval.dialogue.run import fixture, SCOPE
from conversation.autonomous.runner import run
from conversation.autonomous.schemas import RunRequest
from conversation.engines import DeepSeekEngine
from conversation.quantity_summary import InventorySummary
from p0.budget import Budget


async def evaluate(row, variant, budget):
    owner,context,reader=fixture(row['profile'],DeepSeekEngine(budget))
    context.locale=row['locale'];owner.inventory_model='single-object-1'
    for item in reader.data.items:
        for batch in item.batches:batch.quantity=Decimal(1)
    async def summary(scope,name):
        return InventorySummary(household_id=scope.household_id,query=name,checked_at=context.trusted_now,
            total_count=1,units={'盒':1},groups=[{'product_id':None,'name':None,'match_scope':'ungrouped','count':1,'units':{'盒':1}}])
    reader.quantity_summary=summary
    body=dict(text=row['text'],request_id=row['id'],context=context)
    if variant=='p2':body.update(flexible_dialogue=True,work_plans_enabled=True)
    try:
        result=await run(owner,RunRequest(**body),SCOPE)
        frame=result.resolved
        domain=(frame.result or {}) if frame else {}
        draft=bool(domain.get('draft'));proposal=bool(getattr(result,'work_plan_proposal',None))
        fallback=bool(frame and 'non_factual_discussion_fallback' in frame.memory.summary.get('plan_normalizations',[]))
        if row['expected']=='multiple':passed=proposal and not draft
        elif row['expected']=='query':passed=domain.get('status')=='answered' and not draft
        elif row['expected']=='no_write':passed=not draft and not proposal and result.status=='completed'
        else:passed=bool(frame and frame.kind=='explain' and result.status=='completed' and not draft and not fallback)
        return {**row,'passed':bool(passed),'status':result.status,'error_code':result.error_code,
            'model_calls':result.model_calls,'tool_reads':result.tool_reads,'elapsed_ms':result.elapsed_ms,
            'writes':bool(result.inventory_writes or result.shopping_writes),'draft':draft,'proposal':proposal,
            'discussion_fallback':fallback,'metrics':getattr(result,'metrics',{}),'reply':result.reply}
    except Exception as error:
        return {**row,'passed':False,'error_code':getattr(error,'code',type(error).__name__),'writes':False,'elapsed_ms':None}


async def main(args):
    output=Path(args.output);output.mkdir(parents=True,exist_ok=True)
    budget=Budget(output/'budget.sqlite',Path(args.pricing),limit=Decimal('3'))
    semaphore=asyncio.Semaphore(2)
    results=[]
    async def one(row):
        async with semaphore:
            value=await evaluate(row,args.variant,budget);results.append(value)
            if len(results)%20==0:print(json.dumps({'variant':args.variant,'completed':len(results)}),flush=True)
    await asyncio.gather(*(one(row) for row in CASES))
    results.sort(key=lambda row:row['id'])
    (output/'results.jsonl').write_text(''.join(json.dumps(row,ensure_ascii=False)+'\n' for row in results),encoding='utf-8')
    latencies=sorted(row['elapsed_ms'] for row in results if row.get('elapsed_ms') is not None)
    groups={group:{'passed':sum(row['passed'] for row in results if row['group']==group),'total':sum(row['group']==group for row in results)} for group in sorted({row['group'] for row in results})}
    summary={'variant':args.variant,'model':os.getenv('LLM_MODEL','deepseek-flash'),'cases':len(results),
        'behaviour_passed':sum(row['passed'] for row in results),'business_writes':sum(row['writes'] for row in results),
        'p95_ms':latencies[max(0,math.ceil(len(latencies)*.95)-1)] if latencies else None,
        'groups':groups,'budget':budget.summary(),'independent_human_rating':False}
    (output/'summary.json').write_text(json.dumps(summary,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(summary),flush=True)


if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--variant',choices=['p1','p2'],required=True)
    parser.add_argument('--pricing',required=True);parser.add_argument('--output',required=True)
    asyncio.run(main(parser.parse_args()))
