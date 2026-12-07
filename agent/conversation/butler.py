"""Household-wide reads and a short, actionable explanation of registered facts."""
from typing import Literal
from collections import Counter
from decimal import Decimal
from pydantic import AwareDatetime, Field, model_validator
from p0.schemas import Model, Scope
from .dialogue_schemas import Plan, Read


class Item(Model):
    id: str
    name: str
    location: str | None = None
    label_date: str | None = None
    reason: Literal['LABEL_DATE_PASSED', 'LABEL_DATE_NEAR', 'LOW_STOCK'] | None = None
    priority: int | None = None


class Shopping(Model):
    id: str
    name: str
    quantity: str
    unit: str


class InventoryCount(Model):
    name: str
    unit: str
    count: int = Field(gt=0, strict=True)


class ShoppingCount(Model):
    name: str
    quantity: Decimal = Field(ge=0)
    unit: str
    entries: int = Field(gt=0, strict=True)


class Overview(Model):
    scope: Scope
    checked_at: AwareDatetime
    total_count: int = Field(ge=0, strict=True)
    expired_count: int = Field(ge=0, strict=True)
    near_count: int = Field(ge=0, strict=True)
    missing_date_count: int = Field(ge=0, strict=True)
    low_stock_count: int = Field(ge=0, strict=True)
    pending_count: int = Field(ge=0, strict=True)
    attention: list[Item] = Field(max_length=5)
    inventory: list[Item] = Field(max_length=5)
    shopping: list[Shopping] = Field(max_length=5)
    inventory_counts: list[InventoryCount] = Field(default_factory=list, max_length=1000)
    shopping_counts: list[ShoppingCount] = Field(default_factory=list, max_length=1000)

    @model_validator(mode='after')
    def complete_counts(self):
        if self.inventory_counts and (sum(row.count for row in self.inventory_counts) != self.total_count
                or len({(row.name, row.unit) for row in self.inventory_counts}) != len(self.inventory_counts)):
            raise ValueError('Inventory display totals must cover the complete snapshot')
        if self.shopping_counts and (sum(row.entries for row in self.shopping_counts) != self.pending_count
                or len({(row.name, row.unit) for row in self.shopping_counts}) != len(self.shopping_counts)):
            raise ValueError('Shopping display totals must cover all pending entries')
        return self

    def reply(self, focus, english):
        from .language.render import unit
        if self.total_count == 0 and self.pending_count == 0:
            return ('There are no recorded items or pending purchases at home.' if english else
                    '家里暂时没有登记的库存，也没有待购物品。')
        lines = []
        if focus == 'shopping':
            from .presentation import amount
            if not self.pending_count:
                lines.append('Your shopping list is empty.' if english else '采购清单里暂时没有待购物品。')
            elif self.shopping_counts:
                groups = self.shopping_counts[:12]
                amounts = [f'{r.name}: {amount(r.quantity)} {unit(r.unit, r.quantity)}' if english else f'{r.name}{amount(r.quantity)}{r.unit}' for r in groups]
                lines.append('Shopping list: ' + ', '.join(amounts) + '.' if english else '待购有' + '、'.join(amounts) + '。')
                rest = self.pending_count - sum(r.entries for r in groups)
                if rest:
                    lines.append(f'{rest} more entries are in the shopping list.' if english else f'另外还有{rest}项，完整内容可在采购清单中查看。')
            else:
                lines.append(f'You have {self.pending_count} pending shopping entries.' if english else f'采购清单里有 {self.pending_count} 项待购。')
                grouped = Counter()
                for row in self.shopping:
                    grouped[row.name, row.unit] += Decimal(row.quantity)
                lines.extend(f"{name}: {amount(q)} {unit(u, q)}" if english else f'{name}{amount(q)}{u}' for (name, u), q in grouped.items())
                if self.pending_count > len(self.shopping):
                    rest = self.pending_count - len(self.shopping)
                    lines.append(f'{rest} more entries are in the shopping list.' if english else f'这里仅展示部分记录，另有{rest}项可在采购清单中查看。')
            if self.low_stock_count:
                lines.append(f'{self.low_stock_count} stock groups are below their recorded target. Review existing purchases before adding more.' if english else
                             f'还有 {self.low_stock_count} 组库存低于登记的最低目标，可以先核对现有待购，避免重复买。')
        else:
            if focus == 'overview':
                groups = self.inventory_counts
                if not groups and len(self.inventory) == self.total_count:
                    groups = [InventoryCount(name=name, unit='件', count=count)
                              for name, count in Counter(row.name for row in self.inventory).items()]
                if groups:
                    amounts = [f'{r.count} {unit(r.unit, r.count)} of {r.name}' if english else f'{r.count}{r.unit}{r.name}' for r in groups[:12]]
                    lines.append('At home: ' + ', '.join(amounts) + '.' if english else '家里有' + '、'.join(amounts) + '。')
                    rest = self.total_count - sum(r.count for r in groups[:12])
                    if rest > 0:
                        lines.append(f'Plus {rest} other items; open inventory for the full list.' if english else f'另外还有{rest}件物品，完整清单可以在库存中查看。')
                else:
                    # Old cached snapshots contain only a bounded sample.
                    lines.append(f'There are {self.total_count} items at home.' if english else f'家里有{self.total_count}件物品。')
                    lines.append(', '.join(dict.fromkeys(r.name for r in self.inventory)))
            else:
                lines.append(f'There are {self.total_count} recorded items at home.' if english else f'家里目前登记了 {self.total_count} 件物品。')
            if self.expired_count or self.near_count:
                notices = []
                if self.expired_count:
                    notices.append(f'{self.expired_count} past the recorded label date' if english else f'{self.expired_count}件已过登记标签日期')
                if self.near_count:
                    notices.append(f'{self.near_count} due within seven days' if english else f'{self.near_count}件会在七天内到期')
                lines.append(', '.join(notices) + '. Check the label and item.' if english else '其中' + '、'.join(notices) + '，建议先核对标签和实物。')
            elif focus == 'attention':
                lines.append('No recorded label date is past due or due in the next seven days.' if english else '按已登记的标签日期，暂时没有过期或七天内临期的物品。')
            selected = self.attention if focus == 'attention' else []
            labels = {'LABEL_DATE_PASSED': ('label date passed', '已过标签日期'), 'LABEL_DATE_NEAR': ('label date approaching', '标签日期临近'),
                      'LOW_STOCK': ('below stock target', '低于库存目标')}
            details = []
            for row in selected:
                note = labels.get(row.reason, ('', ''))[0 if english else 1]
                details.append(' · '.join(filter(None, (row.name, row.location, note))))
            lines.extend(dict.fromkeys(details))
            if self.missing_date_count and focus == 'attention':
                lines.append(f'{self.missing_date_count} items have no recorded label date yet.' if english else f'另有 {self.missing_date_count} 件未登记标签日期，方便时可以补充。')
            if self.pending_count and focus == 'attention':
                lines.append(f'The shopping list has {self.pending_count} pending entries.' if english else f'采购清单还有 {self.pending_count} 项待购。')
        return '\n'.join(lines)


def literal_plan(text):
    value = text.strip().rstrip('。！？?!').strip().casefold()
    groups = {
        'overview': {'家里有什么库存', '家里有什么', '家里的情况怎么样', '帮我看看家里', '家里现在怎么样', '我的库存里有什么',
                     '你可以帮我看看我的库存里有什么吗', '帮我看看库存里有什么', '看看库存', 'what do we have at home', 'household overview',
                     'what is in my inventory', "what's in my inventory"},
        'attention': {'今天需要关注什么', '今天需要关注什么，分别展示风险和规划资料', '哪些快过期了', '有什么需要处理的', '家里有什么需要注意的', 'what needs attention today', 'what expires soon'},
        'shopping': {'需要补什么', '采购清单有什么', '有哪些待购', '我还需要买什么', 'what should i buy', 'what is on the shopping list'},
    }
    for kind, phrases in groups.items():
        if value in phrases:
            return Plan(speech_act='question', reads=[Read(kind=kind)])
    return None
