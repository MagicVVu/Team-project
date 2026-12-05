"""Specialists consume verified inventory facts; procurement is attested by business."""
import asyncio
import re
import time
from zoneinfo import ZoneInfo

from p0.domain import DomainError
from p1.tools import check_scope
from p2.risk import RiskTool
from p2.schemas import Batch
from p3.forecast import evaluate as forecast
from .decisions import DecisionFacts
from .schemas import Advice, Forecast, Knowledge, KnowledgeQuery, Procurement, Risk

ADVISORY_READS = {"risk", "forecast", "purchase"}
CLEANER = re.compile(r"清洁剂|洗洁精|洗衣液|洁厕|消毒|漂白|洗涤|\b(?:cleaners?|detergent|disinfectant|bleach)\b", re.I)
PACKAGED = re.compile(r"包装|罐头|袋装|盒装|瓶装|\b(?:packaged|canned|bottled|carton)\b", re.I)
OPENED = re.compile(r"开封|拆封|开盖|\b(?:open(?:ed|ing)?|unseal(?:ed)?)\b", re.I)
STORAGE = re.compile(r"存放|储存|贮存|保存|冷藏|冷冻|\b(?:store|storage|refrigerat\w*|freez\w*)\b", re.I)
LABEL = re.compile(r"标签|说明|临期|过期|保质期|\b(?:label|expiry|expires?|expiration|best-before)\b", re.I)
KNOWLEDGE = re.compile(r"为什么|依据|来源|知识|参考|\b(?:why|guidanc\w*|reference|source)\b", re.I)


def topic(text):
    if OPENED.search(text):
        return "opened"
    if STORAGE.search(text):
        return "storage"
    if LABEL.search(text):
        return "label"
    return "general"


def product_kind(row):
    if row.category == "food" and (row.label_expiry or PACKAGED.search(row.name)):
        return "packaged_food"
    if row.category == "household" and CLEANER.search(row.name):
        return "cleaner"
    return None


class RiskPredictionAgent:
    def __init__(self, catalog):
        self.risk = RiskTool(catalog)

    async def assess(self, reader, scope, row, now, timezone, include_forecast):
        snapshot_method = getattr(reader, "planning_context", None)
        snapshot = None
        failure = None
        if snapshot_method:
            try:
                snapshot = await snapshot_method(scope, item_key=row.id)
            except DomainError as error:
                if error.status == 403 or error.code == "INVENTORY_VERSION_CONFLICT":
                    raise
                failure = error.code
            except TimeoutError:
                failure = "PLANNING_CONTEXT_UNAVAILABLE"
        else:
            failure = "PLANNING_CONTEXT_UNAVAILABLE"
        item = None
        if snapshot is not None:
            if snapshot.scope != scope:
                raise DomainError("HOUSEHOLD_FORBIDDEN", "Inventory is outside current household.", 403)
            matches = [(item, batch) for item in snapshot.items for batch in item.batches if batch.id == row.id]
            if len(matches) != 1:
                raise DomainError("INVENTORY_VERSION_CONFLICT", "Selected inventory changed.", 409)
            item, checked = matches[0]
            check_scope(scope, [checked])
            fields = ("version", "quantity", "unit", "status", "location", "label_expiry", "opened_at")
            if any(getattr(checked, field) != getattr(row, field) for field in fields):
                raise DomainError("INVENTORY_VERSION_CONFLICT", "Selected inventory changed.", 409)
            row = checked
        elif not isinstance(row, Batch):
            row = Batch.model_validate(row.model_dump())
        checked_at = snapshot.as_of if snapshot is not None else now
        assessed = self.risk.evaluate(row, checked_at, timezone)
        priority = ("high" if assessed.level in {"red", "orange"}
                    else "normal" if assessed.attention else "low")
        reasons = list(assessed.reason_codes)
        if (assessed.attention and row.label_expiry and row.label_context_valid
                and row.label_date_type != "unknown"
                and (row.label_expiry - checked_at.astimezone(ZoneInfo(timezone)).date()).days <= 3):
            priority = "high"
            reasons.append("PRIORITY_LABEL_DATE")
        prediction = None
        if include_forecast and item is not None:
            result = forecast(item, snapshot, timezone)
            prediction = Forecast(status=result.status, days_remaining=result.remaining_days,
                                  reason_codes=result.reason_codes)
        elif include_forecast:
            prediction = Forecast(status="insufficient_data", reason_codes=[failure])
        risk = Risk(status="needs_review" if assessed.level == "unknown" or failure else "available",
                    level=assessed.level, priority=priority, missing_information=assessed.missing_information,
                    reason_codes=[*reasons, *([failure] if failure else [])],
                    forecast=prediction, rule_versions=assessed.rule_versions)
        version = snapshot.snapshot_id if snapshot else f"batch:{row.version}"
        return risk, version, checked_at


class PlanningActionAgent:
    async def advise(self, reader, scope, row, risk):
        query = getattr(reader, "v15_purchase_suggestion", None)
        # Keep a verified, high-risk or incompatible item out of optional model review.
        if risk.level in {"red", "orange"}:
            return Procurement(status="needs_review", reason_codes=["STOCK_RISK_REQUIRES_REVIEW"])
        if query is None:
            return Procurement(status="unavailable", reason_codes=["PURCHASE_ADVICE_UNAVAILABLE"])
        try:
            advice = await query(scope, row.id)
        except DomainError as error:
            if error.status == 403 or error.code == "INVENTORY_VERSION_CONFLICT":
                raise
            return Procurement(status="unavailable", reason_codes=[error.code])
        except TimeoutError:
            return Procurement(status="unavailable", reason_codes=["PURCHASE_ADVICE_UNAVAILABLE"])
        if advice.item_version != row.version:
            raise DomainError("INVENTORY_VERSION_CONFLICT", "Selected inventory changed.", 409)
        if advice.snapshot_version and advice.snapshot_version != advice.basis_version:
            return Procurement(status="unavailable", reason_codes=["PURCHASE_ADVICE_INVALID"])
        if advice.status == "suggested" and not (
            advice.product_id and advice.basis_version and advice.order_unit
            and advice.suggested_quantity is not None and advice.suggested_quantity > 0
        ):
            return Procurement(status="unavailable", reason_codes=["PURCHASE_ADVICE_INVALID"])
        return advice


class Manager:
    def __init__(self, knowledge):
        self.knowledge = knowledge
        self.planning = PlanningActionAgent()

    async def advise(self, owner, body, scope, row, plan):
        reads = {read.kind for read in plan.reads}
        if (plan.action or plan.write_count or plan.speech_act not in {"question", "request"}
                or not reads.intersection(ADVISORY_READS)):
            return None
        if getattr(row, "category", None) not in {"food", "household"}:
            return None
        now, selected_topic = owner.now(), topic(body.text)
        risk_agent = RiskPredictionAgent(owner.catalog)
        include_knowledge = "risk" in reads or KNOWLEDGE.search(body.text)
        if include_knowledge:
            knowledge_query = KnowledgeQuery(category=row.category, locale=body.context.locale,
                                             topic=selected_topic, product_kind=product_kind(row))
            checked, knowledge = await asyncio.gather(
                self.assess(risk_agent, owner, body, scope, row, now, reads),
                asyncio.to_thread(self.knowledge.retrieve, knowledge_query, now),
            )
        else:
            checked = await self.assess(risk_agent, owner, body, scope, row, now, reads)
            knowledge = None
        risk, version, checked_at = checked
        session = getattr(owner, "_v15_decision_session", None)
        facts = DecisionFacts(locale=body.context.locale, category=row.category, topic=selected_topic,
                              level=risk.level, priority=risk.priority,
                              missing_count=len(risk.missing_information),
                              source_count=len(knowledge.sources) if knowledge else 0)
        if session is not None:
            names = ["risk_priority", "reminder_decision"]
            if knowledge and knowledge.sources:
                names.append("knowledge_relevance")
            decision = await session.decide(names, facts, time.monotonic)
            if decision.get("risk_priority") == "HIGH" and risk.priority == "normal":
                risk.priority = "high"
            reminder_choice = decision.get("reminder_decision")
            if reminder_choice in {"DIGEST", "WAIT"} and risk.priority != "high":
                risk.reminder_preference = "summary" if reminder_choice == "DIGEST" else "review"
            if decision.get("knowledge_relevance") == "UNCERTAIN":
                knowledge = Knowledge(status="no_evidence", reason_codes=["KNOWLEDGE_APPLICABILITY_UNCERTAIN"])
        procurement = await self.planning.advise(owner.reader, scope, row, risk) if "purchase" in reads else None
        if session is not None and procurement is not None:
            choice = await session.decide(["purchase_decision"], facts.model_copy(
                update={"purchase_ready": procurement.status == "suggested"}), time.monotonic)
            if choice.get("purchase_decision") == "VERIFY" and procurement.status == "suggested":
                procurement = procurement.model_copy(update={"status": "needs_review", "suggested_quantity": None,
                    "basis_version": None, "reason_codes": [*procurement.reason_codes, "PURCHASE_APPLICABILITY_UNCERTAIN"]})
        return Advice(object_id=row.id, snapshot_version=version, checked_at=checked_at,
                      risk=risk, knowledge=knowledge, procurement=procurement)

    @staticmethod
    async def assess(risk_agent, owner, body, scope, row, now, reads):
        return await risk_agent.assess(owner.reader, scope, row, now, body.household_timezone, "forecast" in reads)


def lines(advice: Advice, english):
    from ..presentation import status_text, reason_lines
    risk = advice.risk
    result = []
    if risk:
        levels = {"green": "当前规则未触发关注", "yellow": "请检查标签或临期信息",
                  "orange": "优先核对保存和开封条件", "red": "优先核对标签与实物", "unknown": "暂缺可核实资料"}
        english_levels = {"green": "no attention rule triggered", "yellow": "review the label and its date",
                          "orange": "prioritize checking storage and opening conditions",
                          "red": "prioritize checking the label and item", "unknown": "more evidence is needed"}
        result.append(f"Inventory review: {english_levels[risk.level]}." if english
                      else f"库存核对：{levels[risk.level]}。")
        fields = {'label_expiry': ('标签日期', 'label date'), 'opened_at': ('开封日期', 'opening date'),
                  'is_opened': ('是否开封', 'whether it has been opened'), 'storage_condition': ('实际保存条件', 'actual storage conditions'),
                  'label_storage_condition': ('标签保存要求', 'label storage requirements'), 'label_context_valid': ('标签是否仍适用', 'whether the label still applies'),
                  'category': ('物品类别', 'item category'), 'label_date_type': ('标签日期含义', 'label date meaning'),
                  'applicable_reviewed_rule': ('适用的审核规则', 'an applicable reviewed rule'), 'after_open_rule': ('开封后保存规则', 'an after-opening rule')}
        missing = list(dict.fromkeys(fields.get(key, ('相关标签或保存资料', 'relevant label or storage facts'))[bool(english)] for key in risk.missing_information))
        if missing:
            result.append('Still needed: ' + ', '.join(missing) + '.' if english else '还需核对' + '、'.join(missing) + '。')
        if risk.forecast:
            if risk.forecast.status == 'estimated' and risk.forecast.days_remaining is not None:
                days = f"{risk.forecast.days_remaining:.1f}"
                result.append(f"Estimated remaining time: {days} days under recorded usage." if english
                              else f"按已登记消耗估计还可使用 {days} 天。")
            else:
                result.append(status_text(risk.forecast.status, english) + ('.' if english else '。'))
    if advice.knowledge:
        if advice.knowledge.sources:
            source = advice.knowledge.sources[0]
            result.append(f"{source.excerpt} [{source.title}]({source.url})")
        elif not risk:
            result.append("No current, applicable public reference is available." if english else "暂无可核实的适用公开资料。")
    if purchase := advice.procurement:
        if purchase.status == "suggested" and purchase.suggested_quantity is not None:
            amount = f"{purchase.suggested_quantity:f}"
            if english:
                from ..language.render import unit
                result.append(f"Suggested purchase: {amount} {unit(purchase.order_unit, amount)}. Review the suggestion before adding it.")
            else:
                result.append(f"建议补购 {amount} {purchase.order_unit}。请在加入清单前核对。")
        elif purchase.status == "covered":
            result.append("Verified stock and pending purchases cover the target." if english
                          else "已核实库存和待购量覆盖目标。")
        else:
            reasons = reason_lines(purchase.reason_codes, english)
            result.append(('; '.join(reasons) if english else '；'.join(reasons)) + ('.' if english else '。') if reasons else
                          'The purchase amount needs more evidence.' if english else '还缺少计算采购量所需的资料。')
    return result
