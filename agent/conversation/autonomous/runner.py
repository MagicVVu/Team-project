"""Bounded by time and progress, never by a fixed number of model calls."""
import asyncio
import copy
import hashlib
import json
import re
import time

from p0.domain import DomainError
from p0.engines import EngineError
from p1.domain import guard
from ..dialogue import grounded_fields, inventory_question, normalize_move_destination, purchase_only
from ..p85 import flow, render
from ..p85.memory import prepare, delta
from ..p85.schemas import P85Plan, P85ResolveRequest, P85Resolved
from . import engine
from . import physical
from .reads import ReadOnly
from ..butler import literal_plan as household_plan
from .schemas import RunResponse, Decision, Step
from ..language import choose, using

REPAIRABLE = {"UNGROUNDED_FIELD", "UNGROUNDED_SELECTOR", "CANDIDATE_SELECTION_UNGROUNDED", "ACTION_SEMANTIC_CONFLICT", "OVERVIEW_PLAN_MIXED"}
QUESTIONS = {"intent":"你希望我查询资料、登记操作，还是先讨论一下？",
    "object":"你想处理哪个物品或批次？", "quantity":"请补充这次要登记的明确数量。",
    "unit":"请补充数量对应的单位。", "date":"请补充明确的日期。",
    "location":"请补充要使用的位置。", "priority":"你提到了多项修改，想先处理哪一项？"}


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False).encode()).hexdigest()


def merge(previous, current):
    """Keep the latest domain card, plus all previously verified fact blocks."""
    if previous is None: return current.model_copy(deep=True)
    frame = current.model_copy(deep=True)
    old = list(previous.facts.values())
    facts = old + [v for v in current.facts.values() if v not in old]
    frame.facts = {f"f{i}": text for i, text in enumerate(facts)}
    frame.reply = "\n".join(facts)
    frame.evidence = previous.evidence + [v for v in current.evidence if v not in previous.evidence]
    frame.filled_fields = {**previous.filled_fields, **current.filled_fields}
    frame.field_sources = {**previous.field_sources, **current.field_sources}
    frame.truncated |= previous.truncated
    frame.memory.truncated |= previous.memory.truncated
    if frame.result is None and previous.result is not None and not frame.error_code:
        frame.result = copy.deepcopy(previous.result)
        frame.kind = previous.kind
    return frame


def unavailable(frame):
    domain = frame.result or {}
    if domain.get("data_gaps"): return True
    for evidence in frame.evidence:
        value = evidence.get("result", {})
        if value.get("data_gaps"): return True
        for key in ("consumption_summary", "forecast", "recommendations", "risks"):
            for item in value.get(key, []):
                if item.get("status") in {"insufficient_data", "needs_review", "unavailable"} or item.get("missing_information"): return True
    return False


def terminal(frame, plan):
    domain = frame.result or {}
    if frame.error_code:
        if frame.error_code in REPAIRABLE: return None
        if frame.error_code in {"PURCHASE_INTENT_CONFIRM_REQUIRED", "SUMMARY_OBJECT_SELECTION_REQUIRED"}: return "needs_input", "user_input_required"
        return "needs_input", "data_unavailable" if frame.error_code.startswith(("TOOL_", "PLANNING_")) or frame.error_code=="SPECIFICATION_READ_UNAVAILABLE" else "boundary"
    if domain.get("status") == "needs_confirmation": return "needs_confirmation", "confirmation_required"
    if domain.get("inventory_summary") is not None: return "completed", "completed"
    if frame.kind == "clarify" or frame.kind == "needs_input" or domain.get("status") == "needs_clarification":
        return "needs_input", "user_input_required"
    if unavailable(frame): return "needs_input", "data_unavailable"
    rows = domain.get("facts", [])
    from ..presentation import requested_date_fields
    dates = requested_date_fields(frame.original_text)
    if any(read.kind == "location" and any(not r.get("location") for r in rows)
           or read.kind == "dates" and any(any(r.get(field) is None for field in dates) for r in rows)
           for read in plan.reads):
        return "needs_input", "data_unavailable"
    if plan.speech_act in {"social", "discuss", "negation", "hypothesis", "status", "basis", "recall", "new_task"}:
        return "completed", "completed"
    # No actual row/result and no resolvable task is not successful inventory QA.
    if not domain and not frame.answers: return "needs_input", "user_input_required"
    return None


def observation(frame):
    if frame is None: return None
    # Transport IDs and clock stamps are not semantic progress.
    return {"kind":frame.kind, "facts":frame.facts, "error_code":frame.error_code,
            "result":{k:v for k,v in (frame.result or {}).items() if k in
                      {"status", "facts", "missing_fields", "data_gaps", "draft", "candidates"}},
            "filled_fields":frame.filled_fields}


async def _run(owner, body, scope):
    start = time.monotonic()
    deadline = start + min(58, body.remaining_seconds)
    ctx, episodes, memory = prepare(owner, body, scope)
    owner = copy.copy(owner)
    owner.flexible_dialogue = body.flexible_dialogue
    owner._autonomous_context_lease = (scope, ctx.conversation_id, ctx.revision, ctx.trusted_now, deadline)
    reader = owner.reader = ReadOnly(owner.reader, scope, deadline)
    calls, trace, plans = 0, [], []
    decisions = getattr(owner, "v15_decisions", None)
    if body.v15_advice_enabled and decisions is not None:
        def record_decision(attempted, report):
            nonlocal calls
            calls += int(attempted)
            trace.append(Step(step=len(trace)+1, action="jev", model_call=attempted, jev=report))
        owner._v15_decision_session = decisions.session(record_decision, deadline)
    router = getattr(owner, "jev_router", None)
    jev = router.session() if router is not None else None
    verified, last, last_plan = None, None, None
    seen_plans, seen_results = set(), set()
    filled = {}
    pending_hint = None
    original_ask = None
    review_step = None
    deepseek_calls = 0
    semantic_repair_used = False
    format_repair_used, repair_context, work_proposal = False, None, None
    prose_repair_used = False
    empty_completion_repair_used = False
    work_intent = None

    def finish(status, reason, *, reply=None, code=None, fallback=False):
        if jev is not None:
            item = review_step
            if item is None:
                item = Step(step=len(trace)+1, action="jev", model_call=False)
                trace.append(item)
            item.jev = jev.audit(status, reason, deterministic=literal is not None)
        frame = verified.model_copy(deep=True) if verified else last.model_copy(deep=True) if last else None
        if frame and frame.locale!=ctx.locale and last_plan:
            from ..language.render import localize_frame
            localize_frame(frame,P85ResolveRequest(**body.model_dump(exclude={'remaining_seconds', 'work_plans_enabled', 'work_plan_active', 'media_observation'}),plan=last_plan,plan_context_revision=ctx.revision))
        text = reply or (frame.reply if frame else choose("本轮尚未完成，请保留原文并核对原请求。","This turn is incomplete. Keep the original input and check the original request."))
        if reason not in {"completed", "confirmation_required", "user_input_required", "data_unavailable", "boundary"}:
            note = {"deadline":"这次没能全部处理完，已查到的信息和待办进度仍保留，可以稍后继续。",
                "repeated_plan":"目前只能核实以上信息，尚未完成的部分可以继续查询。",
                "no_progress":"这部分暂时还没查清。已保留当前进度，可以继续补充或查询。",
                "model_error":"暂时没能继续处理，已查到的信息和待办进度仍保留，可以稍后继续。",
                "context_limit":"这次要处理的资料较多，可以先选其中一件事继续。",
                "context_refresh_required":"原任务有了变化，需要先读取最新进度。"}[reason]
            if ctx.locale=='en':note={
                'deadline':'The turn reached its time limit. Only the verified partial results are shown.',
                'repeated_plan':'No new information was produced by the repeated plan. Review the verified results before continuing.',
                'no_progress':'No further verified progress was made. Please clarify the unresolved question.',
                'model_error':'I could not continue this time. The verified results and task progress are saved; you can continue later.',
                'context_limit':'The required context exceeds this turn’s capacity. Please narrow the question.',
                'context_refresh_required':'The original task status must be refreshed before continuing.'}[reason]
            text = text+"\n"+note if frame else note
        if frame:
            frame.reply = text
            if last_plan:
                replay_body = P85ResolveRequest(**body.model_dump(exclude={"remaining_seconds", "work_plans_enabled", "work_plan_active", "media_observation"}),
                    remaining_seconds=min(18, max(.001, deadline-time.monotonic())),
                    plan=last_plan, plan_context_revision=ctx.revision)
                frame.memory_delta = delta(replay_body, frame)
        return RunResponse(locale=ctx.locale,request_id=body.request_id, context_revision=ctx.revision, original_text=body.text,
            reply=text, status=status, stop_reason=reason, resolved=frame, plan=last_plan,
            verified_plans=plans, filled_fields=filled, model_calls=calls, tool_reads=reader.calls,
            elapsed_ms=(time.monotonic()-start)*1000, trace=trace,
            error_code=code or (last.error_code if last else None), fallback_used=fallback,
            work_plan_proposal=work_proposal, work_plan_intent=work_intent,
            metrics={'format_repairs': int(format_repair_used), 'expression_rewrites': int(prose_repair_used),
                'empty_completion_repairs': int(empty_completion_repair_used),
                'clarifications': sum(s.action == 'ask' for s in trace) + int(status == 'needs_input')})

    async def review(trigger):
        nonlocal calls, review_step
        if jev is None or review_step is not None:
            return None
        hint = await jev.review(body, ctx, trigger, deadline-time.monotonic(), owner.now())
        attempted = bool(jev.call and jev.call.attempted)
        calls += int(attempted)
        review_step = Step(step=len(trace)+1, action="jev", model_call=attempted)
        trace.append(review_step)
        return hint

    def finish_original_ask():
        nonlocal last, last_plan
        last = last_plan = None
        filled.clear()
        return finish("needs_input", "user_input_required", reply=original_ask, fallback=True)

    if guard(body.text) and not owner.flexible_dialogue:
        literal = P85Plan(speech_act="negation")
    elif re.fullmatch(r"开始新(?:的)?问题(?:[，,]\s*不沿用原对象)?[。！？?!]?", body.text.strip()):
        literal = P85Plan(speech_act="new_task", preserve_active=False)
    elif purchase_only(body.text) and not owner.flexible_dialogue:
        literal = P85Plan(speech_act="discuss")
    elif global_query := household_plan(body.text):
        literal = P85Plan(**global_query.model_dump())
    elif query := inventory_question(body.text, ctx):
        literal = P85Plan(**query.model_dump())
    else:
        literal = flow.literal_plan(body)
    if not literal and getattr(owner,"inventory_model",None)=="single-object-1":
        described=physical.REFERENCE_QUERY.fullmatch(body.text.strip())
        if described:
            literal=P85Plan(speech_act="question",selector={"use_reference":True},
                reads=[{"kind":"quantity" if described[1] in {"数量","还剩多少"} else "location"}])
    pending = Decision(action="resolve", plan=literal) if literal else None
    while True:
        remaining = deadline-time.monotonic()
        if remaining <= 0:
            return finish_original_ask() if original_ask else finish("stopped", "deadline", fallback=True)
        paid = pending is None
        hint, pending_hint = pending_hint, None
        if paid:
            payload = {"original_text":body.text, "context":ctx.model_dump(mode="json"),
                "working_summary":memory.summary,
                "inventory_model":getattr(owner,"inventory_model","batch-quantity-1"),
                "retrieved_episodes":[e.model_dump(mode="json") for e in episodes],
                "observations":observation(last), "verified_facts":verified.facts if verified else {},
                "previous_steps":[s.model_dump() for s in trace if s.action != "jev"][-6:]}
            if body.v15_advice_enabled:
                payload["v15_advice_enabled"] = True
            if body.media_observation or ctx.media_observation:
                payload['media_observation'] = body.media_observation or ctx.media_observation
            payload.update(work_plans_enabled=body.work_plans_enabled, work_plan_active=body.work_plan_active)
            if repair_context is not None:
                payload['format_repair'] = repair_context
            if hint is not None:
                payload["jev_hint"] = hint
            # Do not silently remove active tasks or candidates to fit a prompt.
            while len(json.dumps(payload, ensure_ascii=False).encode()) > 30000 and payload["context"]["history"]:
                payload["context"]["history"].pop(0); memory.truncated = True
            while len(json.dumps(payload, ensure_ascii=False).encode()) > 30000 and payload["retrieved_episodes"]:
                payload["retrieved_episodes"].pop(0); memory.truncated = True
            if len(json.dumps(payload, ensure_ascii=False).encode()) > 30000:
                return finish_original_ask() if original_ask else finish("stopped", "context_limit", fallback=True)
            remaining = deadline-time.monotonic()
            if remaining <= 0:
                return finish_original_ask() if original_ask else finish("stopped", "deadline", fallback=True)
            calls += 1
            deepseek_calls += 1
            if hint is not None:
                jev.hint_sent = True
            try:
                async with asyncio.timeout(min(15, remaining)):
                    decision = await engine.next_step(owner, payload, min(15, remaining))
            except (EngineError, ValueError, TypeError, KeyError, TimeoutError) as error:
                trace.append(Step(step=len(trace)+1, action="model_error", model_call=True,
                                  error_code=getattr(error, "code", "AUTONOMOUS_MODEL_FAILED")))
                if (getattr(error, 'code', '') == 'AUTONOMOUS_DECISION_INVALID' and not format_repair_used
                        and deadline-time.monotonic() > 1):
                    format_repair_used = True
                    repair_context = {'instruction': '修复上次JSON格式，重新按原文输出合法决策，不补造对象或参数。',
                        'validation': getattr(error, 'validation_hint', 'Invalid decision shape'),
                        'candidate': getattr(error, 'candidate', '')[:6000]}
                    continue
                if original_ask:
                    return finish_original_ask()
                return finish("stopped", "deadline" if time.monotonic() >= deadline else "model_error",
                              code=getattr(error, "code", "AUTONOMOUS_MODEL_FAILED"), fallback=True)
        else:
            decision, pending = pending, None
        if (body.work_plans_enabled and not body.work_plan_active and decision.action == 'resolve'
                and (decision.plan.action or decision.plan.write_count > 1) and decision.plan.speech_act == 'request'):
            from ..flexible import explicit_steps
            split = explicit_steps(body.text, allow_shared=decision.plan.write_count > 1)
            if split:
                decision = Decision.model_validate({'action':'decompose','work_plan':{'steps':split}})
        step = Step(step=len(trace)+1, action=decision.action, model_call=paid)
        trace.append(step)
        repair_context = None
        if decision.action == 'work_control':
            if not body.work_plans_enabled or not body.work_plan_active:
                return finish('needs_input', 'user_input_required', reply=choose('请指出要调整的当前任务。', 'Which current task would you like to change?'))
            work_intent = decision.work_control
            last_plan = P85Plan(speech_act='discuss')
            reply = choose('我会核对这组任务的进度，再处理你的调整。', 'I will check the current progress before applying that change.')
            last = verified = P85Resolved(original_text=body.text, kind='explain', reply=reply, facts={'f0':reply}, memory=memory, expression_required=False, locale=ctx.locale)
            return finish('completed', 'completed')
        if decision.action == 'decompose':
            active_pending = bool(ctx.active and ctx.active.task.status == 'needs_confirmation' and not any(
                item.task_id == ctx.active.task.task_id and item.execution_status in {'committed', 'cancelled', 'expired', 'conflict'} for item in ctx.tasks))
            if not body.work_plans_enabled or body.work_plan_active or active_pending:
                return finish('needs_input', 'user_input_required', reply=choose('你还有一项正在处理。可以继续它，或先停止这组任务再安排新的事项。', 'There is an active task. Continue it, or stop it before starting another group.'))
            for item in decision.work_plan.steps:
                positions = [body.text.find(part) for part in item.parts]
                if any(not part.strip() for part in item.parts) or -1 in positions or positions != sorted(positions):
                    return finish('needs_input', 'user_input_required', reply=choose('有一项还没能准确对应你的原话，请指出要先处理的事项。', 'One step could not be matched to your request. Which should we handle first?'))
            work_proposal = decision.work_plan
            last_plan = P85Plan(speech_act='discuss')
            reply = choose('我会按你说的顺序逐项核对，需要修改的事项会先给你看完整预览。', 'I will work through these in order and show a preview before each change.')
            last = verified = P85Resolved(original_text=body.text, kind='explain', reply=reply,
                facts={'f0': reply}, memory=memory, expression_required=False, locale=ctx.locale)
            return finish('completed', 'completed')
        matching_hint = bool(hint and decision.plan and decision.plan.action == hint["candidate_action"]
                             and decision.plan.speech_act == "request" and decision.plan.write_count == 1)
        if original_ask and not matching_hint:
            return finish_original_ask()
        if hint and decision.plan and decision.plan.action and not matching_hint:
            step.error_code = "ACTION_SEMANTIC_CONFLICT"
            if verified and last:
                verified = merge(verified, last)
            return finish("needs_input", "boundary", fallback=True)
        if decision.action == "ask":
            question = QUESTIONS[decision.clarification] if ctx.locale!='en' else {
                'intent':'Would you like to query information, prepare a draft, or discuss an idea?',
                'object':'Which registered item would you like to use?',
                'quantity':'Please provide the exact quantity to record.','unit':'Which unit does that quantity use?',
                'date':'Please provide an unambiguous date.','location':'Please specify the location.',
                'priority':'You requested multiple changes. Which one should be handled first?'}[decision.clarification]
            if paid and deepseek_calls == 1 and decision.clarification == "intent":
                pending_hint = await review("FIRST_INTENT_CLARIFICATION")
                if pending_hint is not None:
                    original_ask = question
                    continue
            return finish("needs_input", "user_input_required", reply=(verified.reply+"\n" if verified else "")+question)
        if decision.action == "finish":
            if not verified or last and last.error_code:
                if owner.flexible_dialogue and not verified and not empty_completion_repair_used and deadline-time.monotonic() > 1:
                    empty_completion_repair_used = True
                    repair_context = {'instruction': '上次给出了空finish，尚未回答用户。普通交流、知识解释和整理建议请resolve/discuss并提供social_reply；实际家庭事实请先resolve读取工具。不要让用户为普通问题补物品信息。'}
                    continue
                if owner.flexible_dialogue and not verified:
                    return finish('needs_input', 'user_input_required', fallback=True, reply=choose(
                        '这次的回复没能组织完整。你的问题还保留着，可以接着这次话题继续。',
                        'I could not finish that reply. Your question is kept, and we can continue from it.'))
                return finish("needs_input", "user_input_required", fallback=True)
            try:
                if decision.template:
                    from ..flexible import template
                    reply = template(decision.template, verified.facts)
                else:
                    reply = render.render(decision.expression, verified) if decision.expression else verified.reply
                return finish("completed", "completed", reply=reply)
            except (ValueError, TypeError):
                return finish("completed", "completed", fallback=True)
        plan = normalize_move_destination(decision.plan, body.text, ctx)
        key = digest(plan.model_dump(mode="json"))
        step.plan_sha256 = key
        if key in seen_plans: return finish("stopped", "repeated_plan", fallback=True)
        seen_plans.add(key)
        # Status facts keep their original timestamp. The backend refreshes and
        # zero-model revalidates plans after a long run, not a forged timestamp.
        if (plan.speech_act in {"status", "basis", "correction", "supplement"}
                and (owner.now()-ctx.trusted_now).total_seconds() > 30):
            last_plan = plan
            return finish("needs_input", "context_refresh_required", fallback=True)
        last_plan = plan
        for name, field in plan.fields.items():
            try:
                values, _ = grounded_fields(plan.model_copy(update={"fields":{name:field}}), body.text, ctx, body.household_timezone)
                filled.update(values)
            except DomainError: pass
        request = P85ResolveRequest(**body.model_dump(exclude={"remaining_seconds", "work_plans_enabled", "work_plan_active", "media_observation"}),
            plan=plan, plan_context_revision=ctx.revision, remaining_seconds=min(18, max(.001, deadline-time.monotonic())))
        try:
            last=physical.precheck(body,plan,memory,filled) if getattr(owner,"inventory_model",None)=="single-object-1" else None
            if last is None:
                async with asyncio.timeout(max(.001, deadline-time.monotonic())):
                    last = await flow.resolve(owner, request, scope)
                if getattr(owner,"inventory_model",None)=="single-object-1":last=physical.project(body,last,plan)
        except DomainError as error:
            if error.status == 403: raise
            return finish("needs_input", "boundary", code=error.code, fallback=True)
        except TimeoutError:
            return finish("stopped", "deadline", fallback=True)
        step.error_code = last.error_code
        if (owner.flexible_dialogue and not prose_repair_used and
                'non_factual_discussion_fallback' in last.memory.summary.get('plan_normalizations', []) and deadline-time.monotonic() > 1):
            prose_repair_used = True
            repair_context = {'instruction': '请直接回应用户的讨论，给通用建议；不要断言未读取的家庭库存或声称执行成功。'}
            continue
        if last.error_code:
            # Legacy error frames retain quoted fields before semantic checks.
            # Only independently grounded values may survive in a loop result.
            last.filled_fields = {k:v for k,v in last.filled_fields.items() if filled.get(k)==v}
        last.memory.truncated |= memory.truncated
        last.truncated |= last.memory.truncated
        domain_status = (last.result or {}).get("status")
        validated_action = not last.error_code and domain_status in {"needs_confirmation", "needs_clarification", "answered"}
        if original_ask and not validated_action and (not last.error_code or last.error_code in REPAIRABLE):
            return finish_original_ask()
        if matching_hint and validated_action:
            jev.hint_adopted = True
        if original_ask:
            # The optional parse cannot introduce another repair loop.
            original_ask = None
            if validated_action:
                decision.finish_after_resolve = True
        signature = digest(observation(last))
        if signature in seen_results: return finish("stopped", "no_progress", fallback=True)
        seen_results.add(signature)
        if not last.error_code:
            verified = merge(verified, last)
            plans.append(plan)
            filled.update(last.filled_fields)
        end = terminal(last, plan)
        if end:
            # An error after a successful read must remain visible as well.
            if last.error_code and verified:
                verified = merge(verified, last)
            return finish(*end)
        if literal and last.error_code:
            return finish("needs_input", "boundary", fallback=True)
        if (literal or decision.finish_after_resolve) and not last.error_code:
            return finish("completed", "completed")
        if last.error_code == "ACTION_SEMANTIC_CONFLICT":
            if semantic_repair_used:
                return finish("stopped", "no_progress", fallback=True)
            semantic_repair_used = True
            pending_hint = await review(last.error_code)


async def run(owner,body,scope):
    with using(body.context.locale):
        return await _run(owner,body,scope)
