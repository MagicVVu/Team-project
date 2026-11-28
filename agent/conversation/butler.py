"""Household-wide reads and a short, actionable explanation of registered facts."""
from typing import Literal
from pydantic import AwareDatetime, Field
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

    def reply(self, focus, english):
        from .language.render import unit
        if self.total_count == 0 and self.pending_count == 0:
            return ('Your household has no recorded items or pending purchases yet. Tell me what you bought, or add your first item.' if english else
                    '家里还没有登记物品或待购事项。可以告诉我刚买了什么，我们先从第一件开始。')
        lines = []
        if focus == 'shopping':
            lines.append(f'You have {self.pending_count} pending shopping entries.' if english else f'采购清单里有 {self.pending_count} 项待购。')
            lines.extend(f"{r.name} · {r.quantity} {unit(r.unit, r.quantity) if english else r.unit}" for r in self.shopping)
            if self.low_stock_count:
                lines.append(f'{self.low_stock_count} stock groups are below their recorded target. Review existing purchases before adding more.' if english else
                             f'还有 {self.low_stock_count} 组库存低于登记的最低目标，可以先核对现有待购，避免重复买。')
            if not self.shopping and not self.low_stock_count:
                lines.append('Tell me what you want to buy, or choose an item to review its target.' if english else '想买什么可以直接告诉我，也可以选一件物品一起核对最低库存目标。')
        else:
            lines.append(f'There are {self.total_count} recorded items at home.' if english else f'家里目前登记了 {self.total_count} 件物品。')
            if self.expired_count or self.near_count:
                lines.append(f'{self.expired_count} are past their label date and {self.near_count} reach it within seven days. Check the label and the item first.' if english else
                             f'其中 {self.expired_count} 件已过登记标签日期，{self.near_count} 件会在七天内到期，建议先看看标签和实物状态。')
            elif focus == 'attention':
                lines.append('No recorded label date is past due or due in the next seven days.' if english else '按已登记的标签日期，暂时没有过期或七天内临期的物品。')
            selected = self.attention if focus == 'attention' or self.attention else self.inventory
            labels = {'LABEL_DATE_PASSED': ('label date passed', '已过标签日期'), 'LABEL_DATE_NEAR': ('label date approaching', '标签日期临近'),
                      'LOW_STOCK': ('below stock target', '低于库存目标')}
            for row in selected:
                note = labels.get(row.reason, ('', ''))[0 if english else 1]
                lines.append(' · '.join(filter(None, (row.name, row.location, note))))
            if self.missing_date_count:
                lines.append(f'{self.missing_date_count} items have no recorded label date yet.' if english else f'另有 {self.missing_date_count} 件未登记标签日期，方便时可以补充。')
            if self.pending_count:
                lines.append(f'The shopping list has {self.pending_count} pending entries.' if english else f'采购清单还有 {self.pending_count} 项待购。')
            lines.append('Which would you like to look at first?' if english else '想先看看哪一件？')
        return '\n'.join(lines)


def literal_plan(text):
    value = text.strip().rstrip('。！？?!').strip().casefold()
    groups = {
        'overview': {'家里有什么库存', '家里有什么', '家里的情况怎么样', '帮我看看家里', '家里现在怎么样', 'what do we have at home', 'household overview'},
        'attention': {'今天需要关注什么', '今天需要关注什么，分别展示风险和规划资料', '哪些快过期了', '有什么需要处理的', '家里有什么需要注意的', 'what needs attention today', 'what expires soon'},
        'shopping': {'需要补什么', '采购清单有什么', '有哪些待购', '我还需要买什么', 'what should i buy', 'what is on the shopping list'},
    }
    for kind, phrases in groups.items():
        if value in phrases:
            return Plan(speech_act='question', reads=[Read(kind=kind)])
    return None
