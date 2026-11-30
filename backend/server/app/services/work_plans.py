"""Persist ordering and reuse the existing conversation/draft/receipt owners."""
from uuid import UUID
import re
from sqlalchemy import select
from app.models import AIDraft
from app.work_plan_models import WorkPlan, WorkStep, WorkOperation
from app.services import draft_execution as execution, conversation as routing, p2_flags


def steps(db, plan):
    return list(db.scalars(select(WorkStep).where(WorkStep.plan_id == plan.id).order_by(WorkStep.position)))


def owned(db, identity, home, plan_id, lock=False):
    execution.membership(db, identity.user.id, home, lock=lock)
    query = select(WorkPlan).where(WorkPlan.id == plan_id, WorkPlan.user_id == identity.user.id, WorkPlan.household_id == home)
    plan = db.scalar(query.with_for_update() if lock else query)
    if plan is None:
        execution.fail('WORK_PLAN_NOT_FOUND', 404)
    return plan


def step_state(db, identity, plan, step):
    if step.state in {'skipped', 'completed'}:
        return step.state
    if step.task_id:
        from app.services.session_memory import live_task
        current = live_task(db, identity, plan.household_id, str(step.task_id))
        task, state = current['task'], current['execution'] or {}
        if state.get('status') == 'committed' and (state.get('receipt') or {}).get('operation_id'):
            return 'completed'
        if state.get('status') in {'conflict', 'expired', 'unknown', 'cancelled'}:
            return 'blocked'
        if task['status'] == 'answered' and not state:
            return 'completed'
        if state.get('status') == 'pending':
            return 'awaiting_confirmation'
        if task['status'] == 'needs_clarification':
            return 'awaiting_input'
        return 'blocked'
    return 'blocked' if step.request_id and step.state != 'queued' else step.state


def view(db, identity, plan):
    rows = steps(db, plan)
    values = [{'id': str(row.id), 'position': row.position, 'text': row.text,
        'status': step_state(db, identity, plan, row), 'task_id': str(row.task_id) if row.task_id else None} for row in rows]
    current = next((row for row in values if row['status'] not in {'completed', 'skipped'}), None)
    status = plan.status
    if status != 'cancelled':
        status = 'completed' if current is None else 'paused' if current['status'] in {'blocked', 'awaiting_input'} else 'active'
    pending = db.scalar(select(WorkOperation).where(WorkOperation.plan_id == plan.id, WorkOperation.response_json.is_(None)))
    return {'id': str(plan.id), 'household_id': str(plan.household_id), 'conversation_id': str(plan.conversation_id),
        'source_request_id': plan.source_request_id, 'revision': plan.revision, 'status': status,
        'current_step_id': current['id'] if current else None, 'steps': values,
        'pending_control': (pending.message_json or {}).get('control') if pending else None}


def latest(db, identity, home, conversation_id):
    if not p2_flags.enabled('work_plans', home) or not conversation_id:
        return None
    plan = db.scalar(select(WorkPlan).where(WorkPlan.user_id == identity.user.id, WorkPlan.household_id == home,
        WorkPlan.conversation_id == UUID(str(conversation_id))).order_by(WorkPlan.created_at.desc(), WorkPlan.id.desc()).limit(1))
    return view(db, identity, plan) if plan else None


def attach(db, identity, turn, understood, info, task):
    if not p2_flags.enabled('work_plans', turn.household_id):
        return None
    proposal = understood.get('work_plan_proposal')
    intent = understood.get('work_plan_intent')
    if intent:
        current = latest(db, identity, turn.household_id, info['conversation_id'])
        if not current or current['status'] in {'completed', 'cancelled'}:
            return current
        pattern = r'停止|结束|取消.*(?:这组|全部|所有)|\bstop\b' if intent == 'stop' else r'跳过|取消这项|先不买|不买了|\bskip\b|cancel this|don.t buy'
        if not re.search(pattern, turn.original_text, re.I) or re.search(r'如果|假如|怎么|如何|\b(?:if|how)\b', turn.original_text, re.I):
            return current
        plan = owned(db, identity, turn.household_id, UUID(current['id']), lock=True)
        if db.scalar(select(WorkOperation).where(WorkOperation.plan_id == plan.id, WorkOperation.response_json.is_(None))):
            return current
        rows = steps(db, plan)
        active = next((row for row in rows if str(row.id) == current['current_step_id']), None)
        if active:
            if re.search(r'不买|don.t buy', turn.original_text, re.I) and active.task_id:
                draft = db.scalar(select(AIDraft).where(AIDraft.task_id == active.task_id))
                if not draft or draft.command_json.get('action') != 'PLAN_ADD':
                    return current
            cancel_step(db, identity, plan, active)
        if intent == 'stop':
            plan.status = 'cancelled'
            for row in rows:
                if step_state(db, identity, plan, row) != 'completed': row.state = 'skipped'
        plan.revision += 1
        db.flush()
        understood['reply'] = ('This group is stopped; completed operations are retained.' if intent == 'stop' else 'This item is skipped. The remaining items are retained.') if info.get('locale') == 'en' else ('这组任务已停止，已完成的操作仍保留。' if intent == 'stop' else '已跳过这一项，其余事项仍保留。')
        return view(db, identity, plan)
    if proposal:
        prior = latest(db, identity, turn.household_id, info['conversation_id'])
        if prior and prior['status'] not in {'completed', 'cancelled'}:
            return prior
        raw = proposal.get('steps', [])
        if not 2 <= len(raw) <= 50:
            execution.fail('WORK_PLAN_INVALID', 503)
        validated = []
        for row in raw:
            parts = row.get('parts', [])
            if not 1 <= len(parts) <= 8 or any(not isinstance(part, str) or not part.strip() for part in parts):
                execution.fail('WORK_PLAN_INVALID', 503)
            positions = [turn.original_text.find(part) for part in parts]
            if -1 in positions or positions != sorted(positions):
                execution.fail('WORK_PLAN_UNGROUNDED', 503)
            text = ' '.join(parts).strip()
            if len(text) > 1000 or text in [value[0] for value in validated]:
                execution.fail('WORK_PLAN_INVALID', 503)
            validated.append((text, parts, positions[-1]))
        # Shared action prefixes may occur at the beginning of several steps.
        # The final evidence fragment anchors each item in the user's order.
        validated.sort(key=lambda value: value[2])
        plan = WorkPlan(user_id=identity.user.id, household_id=turn.household_id,
            conversation_id=UUID(info['conversation_id']), source_request_id=turn.request_id, source_text=turn.original_text)
        db.add(plan)
        db.flush()
        for index, (text, parts, _) in enumerate(validated):
            db.add(WorkStep(plan_id=plan.id, position=index, text=text, parts_json=parts))
        db.flush()
        return view(db, identity, plan)
    if task is not None:
        query = select(WorkStep).join(WorkPlan).where(WorkPlan.user_id == identity.user.id,
            WorkPlan.household_id == turn.household_id, WorkPlan.conversation_id == UUID(info['conversation_id']),
            WorkPlan.status != 'cancelled', WorkStep.request_id == turn.request_id)
        step = db.scalar(query)
        if step:
            step.task_id = task.id
            info['active_task_id'] = str(task.id)
            db.flush()
    elif not proposal and understood.get('kind') == 'explain' and not understood.get('error_code'):
        step = db.scalar(select(WorkStep).join(WorkPlan).where(WorkPlan.user_id == identity.user.id,
            WorkPlan.household_id == turn.household_id, WorkStep.request_id == turn.request_id))
        if step:
            step.state = 'completed'
            db.flush()
    return latest(db, identity, turn.household_id, info['conversation_id'])


def cancel_step(db, identity, plan, step):
    status = step_state(db, identity, plan, step)
    if status == 'completed':
        return
    if step.task_id:
        draft = db.scalar(select(AIDraft).where(AIDraft.task_id == step.task_id))
        if draft:
            state = execution.execution_status(db, identity, draft.id)
            if state['status'] == 'pending':
                from app.execution_schemas import DraftRevision
                task, _ = execution.owned(db, identity, draft.id, lock=True)
                execution.cancel(db, identity, draft.id, DraftRevision(draft_revision=draft.revision, task_revision=task.revision))
            elif state['status'] not in {'cancelled', 'expired', 'conflict'}:
                execution.fail('WORK_PLAN_OUTCOME_UNRESOLVED')
    step.state = 'skipped'


async def control(db, identity, plan_id, body, action, step_id=None):
    from app.services import session_memory as memory
    from app.memory_schemas import Message
    if not p2_flags.enabled('work_plans', body.household_id):
        execution.fail('WORK_PLANS_UNAVAILABLE', 404)
    plan = owned(db, identity, body.household_id, plan_id, lock=True)
    fingerprint = routing.digest({'body': body.model_dump(mode='json'), 'action': action, 'step_id': str(step_id)})
    op = db.scalar(select(WorkOperation).where(WorkOperation.plan_id == plan.id, WorkOperation.request_id == body.request_id))
    if op:
        if op.fingerprint != fingerprint:
            execution.fail('REQUEST_ID_CONFLICT')
        if op.response_json is not None:
            value = {**op.response_json, 'work_plan': view(db, identity, plan)}
            if value.get('response'):
                latest_turn = memory.head(db, identity, plan.household_id)
                value['response'] = {**value['response'], 'current_conversation_revision': memory.meta(latest_turn)['revision'],
                    'active_task': memory.live_task(db, identity, plan.household_id, memory.meta(latest_turn).get('active_task_id'))}
            return value
        if action != 'continue' or not op.message_json:
            execution.fail('WORK_PLAN_OUTCOME_UNRESOLVED')
        message = Message.model_validate(op.message_json['message'])
    else:
        if plan.revision != body.expected_revision:
            execution.fail('WORK_PLAN_REVISION_CONFLICT')
        cursor = routing.cursor(db, identity.user.id)
        if cursor and cursor.processing_nonce and cursor.lease_until and routing.gateway.as_aware(cursor.lease_until) > routing.gateway.now():
            execution.fail('CONVERSATION_PROCESSING')
        latest_turn = memory.head(db, identity, body.household_id)
        if memory.meta(latest_turn).get('conversation_id') != str(plan.conversation_id):
            execution.fail('CONVERSATION_SUPERSEDED')
        if db.scalar(select(WorkOperation).where(WorkOperation.plan_id == plan.id, WorkOperation.response_json.is_(None))):
            execution.fail('WORK_PLAN_OUTCOME_UNRESOLVED')
        if plan.status == 'cancelled':
            execution.fail('WORK_PLAN_STOPPED')
        rows = steps(db, plan)
        for row in rows:
            if step_state(db, identity, plan, row) == 'completed':
                row.state = 'completed'
        current = next((row for row in rows if row.state not in {'completed', 'skipped'}), None)
        op = WorkOperation(plan_id=plan.id, request_id=body.request_id, fingerprint=fingerprint)
        db.add(op)
        if action in {'skip', 'stop'}:
            if action == 'skip' and (current is None or current.id != step_id):
                execution.fail('WORK_STEP_NOT_CURRENT')
            if current:
                cancel_step(db, identity, plan, current)
            if action == 'stop':
                for row in rows:
                    if row.state != 'completed': row.state = 'skipped'
                plan.status = 'cancelled'
            plan.revision += 1
            db.flush()
            op.response_json = {'work_plan': view(db, identity, plan)}
            db.commit()
            return op.response_json
        if current is None:
            plan.status = 'completed'
            plan.revision += 1
            db.flush()
            op.response_json = {'work_plan': view(db, identity, plan)}
            db.commit()
            return op.response_json
        if current.task_id:
            execution.fail('WORK_STEP_REQUIRES_REVIEW')
        if current.request_id:
            from app.conversation_models import ConversationTurn
            prior_turn = db.scalar(select(ConversationTurn).where(ConversationTurn.user_id == identity.user.id,
                ConversationTurn.household_id == plan.household_id, ConversationTurn.request_id == current.request_id))
            if prior_turn is None or prior_turn.phase != 'completed':
                execution.fail('WORK_PLAN_OUTCOME_UNRESOLVED')
        active = memory.live_task(db, identity, plan.household_id, memory.meta(latest_turn).get('active_task_id'))
        if active and (active.get('execution') or {}).get('status') == 'pending':
            execution.fail('WORK_PLAN_ACTIVE_TASK_CONFLICT')
        # A pronoun in the next step may refer to the explicitly confirmed previous item.
        previous = next((row for row in reversed(rows[:current.position]) if row.task_id and row.state == 'completed'), None)
        if previous:
            try:
                source = routing.source_task(db, identity, previous.task_id, plan.household_id)
                reference = routing.issue(db, identity, source)
                if reference:
                    info = {**memory.meta(latest_turn), 'reference': reference, 'focus_task_id': str(source.id)}
                    latest_turn.binding_json = {**latest_turn.binding_json, memory.KEY: info}
            except Exception as error:
                from fastapi import HTTPException
                if not isinstance(error, HTTPException): raise
        message = Message(household_id=plan.household_id, request_id=body.request_id,
            conversation_id=plan.conversation_id, conversation_revision=memory.meta(latest_turn)['revision'],
            text=current.text, locale=memory.meta(latest_turn).get('locale', 'zh-CN'), client_capabilities=['work_plan_v1'])
        current.request_id, current.state = body.request_id, 'awaiting_input'
        plan.revision += 1
        op.message_json = {'message': message.model_dump(mode='json'), 'control': body.model_dump(mode='json')}
        db.commit()  # The existing conversation owner holds no plan locks during model calls.
    response = await memory.send(db, identity, message)
    plan = owned(db, identity, body.household_id, plan_id, lock=True)
    op = db.scalar(select(WorkOperation).where(WorkOperation.plan_id == plan.id, WorkOperation.request_id == body.request_id))
    plan.revision += 1
    db.flush()
    value = {'response': response, 'work_plan': view(db, identity, plan)}
    value['work_plan']['pending_control'] = None
    op.response_json = value
    db.commit()
    return value
