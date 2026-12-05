"""Opt-in Jev decisions over categorical facts; callers enforce business bounds."""
import asyncio
import os
from dataclasses import dataclass
from typing import Literal

from pydantic import Field
from p0.schemas import Model
from jev.config import CACHE, MODEL, Config
from jev.providers import LiveProvider, fingerprint
from jev.questions import choice, validate_response
from jev.schemas import CallTrace, JevError, WireResponse

from .schemas import Category, Locale, Priority, Topic

QUESTIONS = {
    "risk_priority": choice("Rank attention to an already verified item condition. Preserve risk level.",
                            {"HIGH": "Review soon.", "NORMAL": "Ordinary review.", "LOW": "No special attention."}),
    "reminder_decision": choice("Choose an advisory presentation. Never override reminders or their frequency.",
                                {"ITEM": "Eligible for its own entry.", "DIGEST": "Prefer daily summary.", "WAIT": "Needs review."}),
    "purchase_decision": choice("Review the status of an existing calculation. Never change quantities or act.",
                                {"SHOW": "Show the verified calculation.", "VERIFY": "More facts are needed."}),
    "knowledge_relevance": choice("Determine whether an already selected general topic matches the question category.",
                                  {"RELEVANT": "Evidence addresses the topic.", "UNCERTAIN": "Scope or topic is unclear."}),
}


class DecisionFacts(Model):
    locale: Locale
    category: Category | Literal["unknown", "medicine"]
    topic: Topic
    level: Literal["green", "yellow", "orange", "red", "unknown"] | None = None
    priority: Priority | None = None
    missing_count: int = Field(default=0, ge=0, le=50)
    source_count: int = Field(default=0, ge=0, le=4)
    purchase_ready: bool | None = None


@dataclass(frozen=True)
class Router:
    provider: object
    enabled: frozenset[str]

    def __post_init__(self):
        if not self.enabled <= QUESTIONS.keys():
            raise ValueError("Unsupported V15_JEV_NODES value")

    def session(self, trace, deadline):
        return Session(self, trace, deadline)


def from_environment():
    names = frozenset(item.strip() for item in os.getenv("V15_JEV_NODES", ",".join(QUESTIONS)).split(",") if item.strip())
    if not names:
        return None
    config = Config.from_environment()
    router = Router(LiveProvider(config), names)
    return router if config.api_key else None


class Session:
    def __init__(self, router, trace, deadline):
        self.router, self.record, self.deadline = router, trace, deadline
        self.calls = 0
        self.decided = set()

    async def decide(self, names, facts, now):
        selected = [name for name in names if name in self.router.enabled and name not in self.decided]
        remaining = self.deadline - now()
        if not selected or self.calls >= 2 or remaining < 2.5:
            return {}
        self.calls += 1
        self.decided.update(selected)
        payload = {"model": MODEL, "state": facts.model_dump(mode="json", exclude_none=True),
                   "questions": {name: QUESTIONS[name] for name in selected}}
        trace = CallTrace(phase=self.calls, source=self.router.provider.source, fingerprint=fingerprint(payload))
        answers = {}
        try:
            async with asyncio.timeout(min(2, remaining - .25)):
                if trace.source == "live" and CACHE.is_symlink() and not CACHE.exists():
                    CACHE.resolve().mkdir(parents=True, exist_ok=True)
                response = await self.router.provider.ask(payload, trace)
                checked = validate_response(WireResponse.model_validate(response), payload)
                answers = {key: answer.choice for key, answer in checked.answers.items()
                           if answer.probabilities[answer.choice] >= .90}
        except (JevError, TimeoutError, ValueError, TypeError, OSError, KeyError) as error:
            trace.status = "error"
            trace.error_code = getattr(error, "code", "V15_DECISION_UNAVAILABLE")
        finally:
            report = {"protocol_version": "v15-jev-decisions-1", "nodes": selected,
                      "accepted": answers, "call": trace.model_dump(mode="json")}
            self.record(trace.attempted, report)
        return answers
