"""Selective, advisory Jev review for authenticated autonomous turns."""
import asyncio
import re
import time
from dataclasses import dataclass
from datetime import timedelta

from p0.text import actions

from .config import Config, MODEL, CACHE
from .providers import LiveProvider, fingerprint
from .questions import choice, validate_response
from .schemas import CallTrace, JevError, WireResponse

PROTOCOL = "p9-selective-review-1"
QUESTION = "action_intent"


@dataclass(frozen=True)
class Options:
    timeout_seconds: float = 2.0

    def __post_init__(self):
        if not 0 < self.timeout_seconds <= 2:
            raise ValueError("Jev runtime timeout must be at most two seconds")


class Router:
    def __init__(self, provider, *, options=None):
        self.provider = provider
        self.options = options or Options()

    def session(self):
        return Session(self)


def from_environment(mode):
    if mode != "assist":
        raise ValueError("unknown Jev runtime mode")
    return Router(LiveProvider(Config.from_environment()))


def explicit_action(text):
    from conversation.dialogue import explicit_list_add, purchase_intention
    found = actions(text)
    if (len(found) != 1 or not re.search(r"[\u4e00-\u9fff]", text)
            or re.search(r"不要|别|不想|没(?:有)?(?:喝|吃|用|丢|扔|买|移动|开封)|"
                         r"如果|假如|假设|可能|要不要|能不能|可不可以|是否|是不是|吗|[?？]|"
                         r"然后|顺便|同时|再(?:把|喝|吃|用|消耗|丢|扔|开封|移|挪|搬|买|新增|入库)|"
                         r"以及|、|分别|都要|告诉我|怎么|如何|为什么|"
                         r"有人说|说过|说[：:]|[“”「」]|快(?:喝|吃|用)完|补货建议", text)
            or purchase_intention(text)):
        return None
    action = found.pop()
    if action == "PLAN_ADD" and not explicit_list_add(text):
        return None
    if action in {"CONSUME", "DISCARD"}:
        if re.search(r"一半|半件|半盒|半瓶|半袋|一口|一些|一点|50[%％]", text):
            return None
        if action == "CONSUME" and not re.search(r"(?:喝|吃|用)(?:完|掉|了|光)|消耗|减去|减少", text):
            return None
    if action == "MOVE" and not re.search(r"(?:移动到|移到|移至|挪到|搬到)\s*[^\s。！？!?,，]", text):
        return None
    if action == "OPEN" and not re.search(r"今天|昨天|\d{4}-\d{2}-\d{2}", text):
        return None
    return action


class Session:
    def __init__(self, router):
        self.router = router
        self.trigger = self.candidate_action = None
        self.answers = {}
        self.call = None
        self.status = "bypassed"
        self.reason = None
        self.elapsed_ms = 0
        self.hint_sent = self.hint_adopted = False

    async def review(self, body, context, trigger, remaining, now):
        self.trigger = trigger
        if context.locale != "zh-CN":
            self.reason = "LOCALE_NOT_SUPPORTED"
            return None
        if remaining < 5:
            self.reason = "INSUFFICIENT_TIME"
            return None
        references = [*context.choices, *([context.reference] if context.reference else [])]
        if (context.reference_error or len(context.choices) > 1
                or any(not ref.issued_at <= now < ref.expires_at
                       or ref.expires_at - ref.issued_at > timedelta(minutes=15) for ref in references)
                or context.active and context.active.task.status in {"needs_clarification", "needs_confirmation"}):
            self.reason = "CONTEXT_REQUIRES_ORIGINAL_FLOW"
            return None
        self.candidate_action = explicit_action(body.text)
        if not self.candidate_action:
            self.reason = "NO_SINGLE_EXPLICIT_ACTION"
            return None

        started = time.monotonic()
        state = {"origin": "authenticated_business_request", "text": body.text,
                 "candidate_action": self.candidate_action, "protocol_version": PROTOCOL}
        questions = {QUESTION: choice(
            "只判断原文是否明确表达 state.candidate_action。不要推断库存、补字段或决定执行。",
            {"AFFIRMATIVE": "原文明确请求或报告该单一动作。",
             "NO_CLEAR_ACTION": "原文是问句、否定、假设、引用、采购意向或其他动作。",
             "UNCERTAIN": "含义不确定或有多个可能的动作。"})}
        payload = {"model": MODEL, "state": state, "questions": questions}
        self.call = CallTrace(phase=1, source=self.router.provider.source, fingerprint=fingerprint(payload))
        self.status = "fallback"
        try:
            async with asyncio.timeout(self.router.options.timeout_seconds):
                # A mounted legacy cache may lack the Docker child directory.
                if self.router.provider.source == "live" and CACHE.is_symlink() and not CACHE.exists():
                    CACHE.resolve().mkdir(parents=True, exist_ok=True)
                response = await self.router.provider.ask(payload, self.call)
                response = validate_response(WireResponse.model_validate(response), payload)
            self.answers = response.answers
            answer = self.answers[QUESTION]
            if answer.choice != "AFFIRMATIVE":
                self.reason = "ACTION_NOT_AFFIRMED"
            elif answer.probabilities[answer.choice] < .90:
                self.reason = "LOW_SELECTED_PROBABILITY"
            else:
                self.status = "hint_ready"
                return {"protocol_version": PROTOCOL, "candidate_action": self.candidate_action,
                        "assessment": "AFFIRMATIVE", "execution_authorized": False}
        except (JevError, TimeoutError, OSError, ValueError, TypeError, KeyError) as error:
            self.reason = getattr(error, "code", "JEV_TIMEOUT" if isinstance(error, TimeoutError) else "JEV_UNAVAILABLE")
            self.call.status, self.call.error_code = "error", self.reason
        finally:
            self.elapsed_ms = (time.monotonic() - started) * 1000
        return None

    def audit(self, final_status, stop_reason, *, deterministic=False):
        reason = self.reason
        if self.trigger is None:
            reason = "DETERMINISTIC_ROUTE" if deterministic else "NO_REVIEW_TRIGGER"
        return {"protocol_version": PROTOCOL, "source": self.router.provider.source,
                "trigger": self.trigger, "candidate_action": self.candidate_action,
                "status": "adopted" if self.hint_adopted else self.status, "reason": reason,
                "elapsed_ms": self.elapsed_ms, "hint_sent": self.hint_sent, "hint_adopted": self.hint_adopted,
                "final_status": final_status, "stop_reason": stop_reason,
                "nodes": {key: answer.model_dump(mode="json", exclude_none=True) for key, answer in self.answers.items()},
                "call": self.call.model_dump(mode="json") if self.call else None, "calibrated": False}
