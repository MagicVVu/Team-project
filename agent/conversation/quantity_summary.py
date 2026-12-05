"""Verified household item counts, grouped by business product identity."""
import re
from collections import Counter
from typing import Annotated, Literal

from pydantic import AwareDatetime, Field, model_validator
from p0.schemas import Model
from .language.render import unit

Count = Annotated[int, Field(strict=True, gt=0)]


class InventoryGroup(Model):
    product_id: str | None
    name: str | None
    match_scope: Literal["whole_group", "matching_members", "ungrouped"]
    count: Count
    units: dict[str, Count]


class InventorySummary(Model):
    household_id: str
    query: str
    checked_at: AwareDatetime
    total_count: Annotated[int, Field(strict=True, ge=0)]
    units: dict[str, Count]
    groups: list[InventoryGroup]

    @model_validator(mode="after")
    def consistent(self):
        totals = Counter()
        seen = set()
        for group in self.groups:
            if (group.product_id in seen or sum(group.units.values()) != group.count
                    or (group.product_id is None) != (group.match_scope == "ungrouped")
                    or group.product_id is not None and not group.name):
                raise ValueError("Invalid inventory group")
            seen.add(group.product_id)
            totals.update(group.units)
        if dict(totals) != self.units or sum(totals.values()) != self.total_count:
            raise ValueError("Incomplete inventory summary")
        return self

    def reply(self, english):
        def amounts(units):
            return " + ".join(f"{n} {unit(u, n)}" if english else f"{n} {u}" for u, n in units.items())

        n = self.total_count
        total = amounts(self.units) if len(self.units) == 1 else (
            f"{n} item{'s' if n != 1 else ''}" if english else f"{n} 件")
        lines = [f"{self.query} in stock: {total}." if english else f"{self.query}共 {total}。"]
        if len(self.units) == 1:
            # Identity and packaging differences remain in the structured result.
            return lines[0]
        for group in self.groups:
            name = group.name or ("Other matching items" if english else "其他同名物品")
            label = ("matching items " if english else "所问物品 ") if group.match_scope == "matching_members" else ""
            lines.append(f"{name} · {label}{amounts(group.units)}")
        return "\n".join(lines)


# Singular references, filtered quantities and measured amounts use the scoped object flow.
RESTRICTED = re.compile(r"(?:这|那|第)(?:一|二|三|\d+)?(?:盒|件|瓶|袋|批|个|组)|它|冰箱|冷藏|冷冻|临期|过期|开封|毫升|千克|多少克|多少升|"
                        r"位置|在哪|日期|分别|顺便|以及|[、]|"
                        r"\b(?:and|it|this|that|selected|second|fridge|freezer|expired|opened|grams?|litres?|liters?|ml|kg)\b", re.I)
PREFIX_QUERY = re.compile(
    r"(?:家里|库存里)?(?:还剩|还有|有|剩)(?:几|多少)(?:件|盒|袋|瓶|个|份|包)?(?P<zh>[\w·-]{1,40}?)(?:呢|呀)?"
    r"|how (?:much|many)\s+(?:(?:boxes|cartons|bottles|packs|bags) of\s+)?(?P<en>[a-z][a-z -]{0,65}?)"
    r"(?:\s+(?:do (?:we|I) have(?: left)?|is (?:left|in stock)|are (?:left|in stock)|is there|remains|left))?", re.I)


def prefix_query_name(text):
    match = PREFIX_QUERY.fullmatch(text.strip().rstrip("？?。.! "))
    if match and not RESTRICTED.search(text):
        name = match["zh"] or match["en"]
        if name in {"件", "盒", "袋", "瓶", "个", "份", "包"}:
            return None
        if not re.search(r"怎么|为什么|需要|才够|用完|要买|多少|在哪|\b(?:do|would|should|can|is|are|have|need|will|in|for)\b", name, re.I):
            return name
    return None
