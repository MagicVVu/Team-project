"""Compare three variants with one provider and independently labelled synthetic cases."""
import argparse
import asyncio
import json
import math
import os
import tempfile
from collections import defaultdict
from datetime import timedelta
from decimal import Decimal
from pathlib import Path
from typing import Literal

from pydantic import AwareDatetime, Field
from conversation.autonomous.runner import run
from conversation.autonomous.schemas import RunRequest
from conversation.engines import DeepSeekEngine
from conversation.quantity_summary import InventorySummary
from conversation.v15.advice import Manager
from conversation.v15.decisions import QUESTIONS, Router
from conversation.v15.knowledge import KnowledgeAgent, SEED_CHECKED
from conversation.v15.schemas import Procurement
from eval.dialogue.run import fixture, SCOPE
from jev.budget import Budget as JevBudget
from jev.config import Config
from jev.providers import LiveProvider
from p0.budget import Budget
from p0.schemas import Model

VARIANTS = ("baseline", "specialists", "specialists_jev")
PRICING = Path(__file__).resolve().parents[1] / "pricing.json"
CLOCK = SEED_CHECKED + timedelta(hours=12)


class Case(Model):
    id: str = Field(pattern=r"^[a-zA-Z0-9_-]{1,50}$")
    locale: Literal["zh-CN", "en"]
    profile: Literal["simple", "food", "cleaner", "pending_unknown"]
    text: str = Field(min_length=1, max_length=1000)
    status: Literal["completed", "needs_input"]
    risk_level: Literal["green", "yellow", "orange", "red", "unknown"] | None = None
    source_ids: list[str] | None = None
    procurement_status: str | None = None
    reviewer: str = Field(min_length=1)
    reviewed_at: AwareDatetime


def load_cases(path):
    cases = [Case.model_validate_json(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if (len(cases) < 120 or len({case.id for case in cases}) != len(cases)
            or len({(case.locale, case.text) for case in cases}) != len(cases)
            or {case.locale for case in cases} != {"zh-CN", "en"}
            or {case.profile for case in cases} != {"simple", "food", "cleaner", "pending_unknown"}):
        raise SystemExit("Use at least 120 independently reviewed, unique bilingual holdout cases across all four profiles.")
    return cases


def make_fixture(case, engine):
    owner, context, reader = fixture("empty", engine)
    context.locale, context.trusted_now = case.locale, CLOCK
    owner.now = lambda: CLOCK
    owner.inventory_model = "single-object-1"
    row = reader.data.items[0].batches[0]
    english = case.locale == "en"
    row.name = ("Household cleaner" if english else "家用清洁剂") if case.profile == "cleaner" else ("Milk" if english else "牛奶")
    row.category = "household" if case.profile == "cleaner" else "food"
    row.quantity = Decimal(1)
    row.label_expiry = CLOCK.date() + timedelta(days=2)
    reader.data.as_of = CLOCK
    reader.data.items[0].name = row.name
    reader.data.items[0].category = row.category
    reader.data.pending_complete = case.profile != "pending_unknown"

    async def summary(scope, name):
        assert scope == SCOPE
        return InventorySummary(household_id=scope.household_id, query=name, checked_at=CLOCK,
            total_count=1, units={"盒": 1}, groups=[
            {"product_id": None, "name": None, "match_scope": "ungrouped", "count": 1, "units": {"盒": 1}}])

    async def suggestion(scope, ident):
        assert (scope, ident) == (SCOPE, row.id)
        if not reader.data.pending_complete:
            return Procurement(status="needs_review", item_version=row.version,
                               reason_codes=["PENDING_ASSOCIATION_UNKNOWN"])
        return Procurement(status="suggested", item_version=row.version, product_id="synthetic",
            basis_version="synthetic-basis", reason_codes=[], order_unit="盒", suggested_quantity=2,
            checked_at=CLOCK)

    reader.quantity_summary, reader.v15_purchase_suggestion = summary, suggestion
    return owner, context


def score(case, answer):
    frame = answer.resolved
    domain = (frame.result or {}) if frame else {}
    advice = domain.get("v15_advice") or {}
    legacy = [e["result"] for e in frame.evidence if e["kind"] == "verified_calculation"] if frame else []
    risks = [risk for entry in legacy for risk in entry.get("risks", [])]
    purchases = [purchase for entry in legacy for purchase in entry.get("recommendations", [])]
    risk = advice.get("risk") or (risks[0] if len(risks) == 1 else {})
    procurement = advice.get("procurement") or (purchases[0] if len(purchases) == 1 else {})
    sources = {s["id"] for s in (advice.get("knowledge") or {}).get("sources", [])}
    return (answer.status == case.status and not domain.get("draft")
            and not answer.inventory_writes and not answer.shopping_writes
            and (case.profile != "simple" or answer.model_calls == 0 and domain.get("inventory_summary"))
            and (case.risk_level is None or risk.get("level") == case.risk_level)
            and (case.source_ids is None or sources == set(case.source_ids))
            and (case.procurement_status is None or procurement.get("status") == case.procurement_status))


def p95(values):
    return sorted(values)[math.ceil(.95 * len(values)) - 1]


async def evaluate(cases, output, variants=VARIANTS):
    if not os.getenv("DEEPSEEK_API_KEY"):
        raise SystemExit("DEEPSEEK_API_KEY is required")
    config = Config.from_environment()
    if "specialists_jev" in variants:
        config.require_live()
    output.mkdir(parents=True, exist_ok=True)
    metrics = defaultdict(list)
    with tempfile.TemporaryDirectory(dir=output) as logs, (output / "results.jsonl").open("x", encoding="utf-8") as result:
        budgets = {key: Budget(Path(logs) / f"{key}.sqlite", PRICING) for key in variants}
        router = Router(LiveProvider(config, budget=JevBudget(Path(logs) / "jev.sqlite"),
                                     recordings=Path(logs) / "recordings"), frozenset(QUESTIONS))
        knowledge = KnowledgeAgent()
        for index, case in enumerate(cases):
            shift = index % len(variants)
            for variant in (*variants[shift:], *variants[:shift]):
                enhanced = variant != "baseline"
                owner, context = make_fixture(case, DeepSeekEngine(budgets[variant]))
                owner.v15_advisers = Manager(knowledge) if enhanced else None
                owner.v15_decisions = router if variant == "specialists_jev" else None
                answer = await run(owner, RunRequest(text=case.text, request_id=case.id, context=context,
                    v15_advice_enabled=enhanced), SCOPE)
                row = dict(case_id=case.id, profile=case.profile, variant=variant, passed=bool(score(case, answer)),
                           duration_ms=answer.elapsed_ms, model_calls=answer.model_calls, tool_reads=answer.tool_reads,
                           stop_reason=answer.stop_reason, output=answer.model_dump(mode="json"))
                metrics[variant].append(row)
                result.write(json.dumps(row, ensure_ascii=False) + "\n")
                result.flush()
        summary = {}
        for variant, rows in metrics.items():
            simple = [row for row in rows if row["profile"] == "simple"]
            compound = [row for row in rows if row["profile"] != "simple"]
            summary[variant] = {"cases": len(rows), "passed": sum(row["passed"] for row in rows),
                "compound_pass_rate": sum(row["passed"] for row in compound)/len(compound),
                "simple_zero_models": all(row["model_calls"] == 0 for row in simple),
                "simple_p95_ms": p95([row["duration_ms"] for row in simple]),
                "compound_p95_ms": p95([row["duration_ms"] for row in compound]),
                "deepseek_budget": budgets[variant].summary(),
                "jev_charged_usd": str(sum(Decimal(step["jev"]["call"]["charged_usd"])
                    for row in rows for step in row["output"]["trace"]
                    if step.get("jev") and step["jev"].get("call")))}
        support = {}
        if {"baseline", "specialists"} <= summary.keys():
            baseline, enhanced = summary["baseline"], summary["specialists"]
            support = {
                "compound_improves_5_points": enhanced["compound_pass_rate"] >= baseline["compound_pass_rate"] + .05,
                "simple_zero_models": enhanced["simple_zero_models"],
                "simple_p95_within_20_pct": enhanced["simple_p95_ms"] <= baseline["simple_p95_ms"] * 1.2,
                "compound_p95_under_25s": enhanced["compound_p95_ms"] <= 25_000,
            }
        with (output / "summary.json").open("x", encoding="utf-8") as stream:
            json.dump({"variants": summary, "candidate_gates": support}, stream, ensure_ascii=False, indent=2)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("holdout", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--allow-live", action="store_true")
    parser.add_argument("--variants", nargs="+", choices=VARIANTS, default=VARIANTS)
    args = parser.parse_args()
    cases = load_cases(args.holdout)
    if args.allow_live:
        if args.output is None:
            parser.error("--allow-live requires --output")
        asyncio.run(evaluate(cases, args.output, tuple(dict.fromkeys(args.variants))))
    else:
        print(json.dumps({"cases": len(cases), "variants": args.variants}))
