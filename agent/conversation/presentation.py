"""Display verified values without exposing protocol fields or merging records."""
from collections import OrderedDict
from decimal import Decimal
import re


STATUS = {
    'complete': ('记录完整', 'complete records'),
    'partial': ('记录不完整', 'partial records'),
    'available': ('资料可用', 'available'),
    'estimated': ('有条件的估计', 'conditional estimate'),
    'suggested': ('采购建议', 'purchase suggestion'),
    'covered': ('库存和已确认待购已覆盖目标', 'stock and linked purchases cover the target'),
    'current_zero': ('当前登记库存为零', 'recorded stock is zero'),
    'no_recorded_consumption': ('没有已登记的有效消耗', 'no recorded consumption'),
    'insufficient_data': ('记录不足，暂时无法可靠估计', 'not enough records for a reliable estimate'),
    'needs_review': ('资料还需核对', 'the evidence needs review'),
    'unavailable': ('目前资料不足', 'the required evidence is unavailable'),
    'unknown': ('资料待核对', 'the evidence needs checking'),
    'excluded': ('不纳入自动采购', 'excluded from automatic purchasing'),
    'green': ('当前规则未触发关注项', 'no current attention rule was triggered'),
    'yellow': ('需要关注标签日期', 'check the label date'),
    'orange': ('优先核对保存及开封条件', 'prioritize storage and opening conditions'),
    'red': ('优先核对标签及实物', 'prioritize the label and physical item'),
}

REASONS = {
    'LABEL_DATE_PASSED': ('已过登记的标签日期，请核对实物', 'The recorded label date has passed; check the physical item'),
    'BEST_BEFORE_PASSED': ('已过登记的最佳食用日期，请核对标签及实物', 'The recorded best-before date has passed; check the label and item'),
    'LABEL_DATE_NEAR': ('登记的标签日期临近', 'The recorded label date is approaching'),
    'STORAGE_MISMATCH': ('实际保存条件与标签要求不符', 'Recorded storage does not match the label requirements'),
    'OPEN_WINDOW_REACHED': ('已达到登记的开封使用期限', 'The recorded after-opening period has been reached'),
    'OPEN_RULE_REQUIRED': ('缺少该商品的开封后保存规则', 'The product needs an after-opening storage rule'),
    'INFORMATION_INCOMPLETE': ('标签或保存信息不完整', 'Label or storage information is incomplete'),
    'DATE_CONFLICT': ('登记日期存在矛盾', 'The recorded dates conflict'),
    'RULE_CONFLICT': ('适用规则存在冲突，需要审核', 'Conflicting rules need review'),
    'PRODUCT_UNIT_CONFLICT': ('商品记录的单位不兼容，不能直接合计', 'Product units are incompatible and cannot be added together'),
    'PRODUCT_COVERAGE_UNKNOWN': ('该商品的消耗记录完整性还需核对', 'Product consumption coverage needs checking'),
    'PRODUCT_USABLE_QUANTITY_UNKNOWN': ('该商品的可用量还需核对', 'Usable product stock needs checking'),
    'PRODUCT_PREFERENCES_NOT_AGGREGATED': ('请明确该商品的采购目标和偏好', 'Set the product purchase target and preferences'),
    'PRODUCT_EXPIRED_BATCH_PRESENT': ('部分物品已过登记标签日期', 'Some items are past their recorded label date'),
    'PRODUCT_EXPIRY_UNKNOWN': ('部分物品缺少标签日期', 'Some items have no recorded label date'),
    'STOCK_VERIFICATION_REQUIRED': ('请先盘点并登记核对时间', 'Check the physical stock and record when it was checked'),
    'STOCK_VERIFICATION_STALE': ('库存核对记录已过时，请重新核对', 'The stock check is out of date'),
    'STOCK_VERIFICATION_FUTURE': ('库存核对时间需要更正', 'Correct the stock check date'),
    'FEWER_THAN_14_COMPLETE_DAYS': ('完整观察记录不足14天', 'Fewer than 14 complete days have been recorded'),
    'TOO_FEW_CONSUMPTION_EVENTS_OR_DATES': ('有效消耗记录还太少', 'There are too few recorded consumption events or dates'),
    'RECORDING_COMPLETENESS_UNKNOWN': ('还不能确认消耗记录是否完整', 'Consumption record completeness is unknown'),
    'NO_COMPLETE_COVERAGE_DAYS': ('缺少完整记录日', 'No complete recording days are available'),
    'HISTORY_TRANSPORT_INCOMPLETE': ('历史记录没有读取完整', 'The history was not fully retrieved'),
    'UNEXPLAINED_STOCKOUT_OR_ADJUSTMENT': ('有断货或库存调整需要核对', 'Stockouts or adjustments need checking'),
    'PENDING_INCOMPLETE': ('待购清单没有读取完整', 'The shopping list was not fully retrieved'),
    'PENDING_ASSOCIATION_UNKNOWN': ('部分待购物品的归属需要核对，不能当作没有待购', 'Some pending purchases need linking; they cannot be treated as zero'),
    'USABLE_STOCK_REQUIRES_REVIEW': ('请核对可用库存和保存情况', 'Review usable stock and storage conditions'),
    'EXPLICIT_PURCHASE_PREFERENCES_REQUIRED': ('请先设置目标库存或采购周期', 'Set a stock target or purchase cycle first'),
    'MEDICINE_PROCUREMENT_OUT_OF_SCOPE': ('药品需求请与专业人员核对', 'Check medicine needs with a qualified professional'),
    'NO_RECORDED_CONSUMPTION': ('没有已登记的有效消耗，不代表实际没有消耗', 'No consumption is recorded; this does not mean none occurred'),
    'BUSINESS_PURCHASE_QUANTITY_INVALID': ('采购量或包装规格需要核对', 'Review the order amount and package size'),
    'RECORDED_TARGET_SHORTFALL': ('库存和已确认待购尚未覆盖目标', 'Stock and linked purchases are below the target'),
    'HUMAN_RULE_REVIEW_REQUIRED': ('缺少经审核的适用规则', 'An applicable reviewed rule is missing'),
    'PURCHASE_RULE_REVIEW_REQUIRED': ('采购规则尚未完成审核', 'The purchasing rule has not been reviewed'),
    'PROCUREMENT_SOURCE_REQUIRED': ('请先明确采购建议对应的商品', 'Identify which product the purchase refers to'),
    'PRODUCT_CONSUMPTION_COVERAGE_UNAVAILABLE': ('该商品缺少完整消耗记录', 'Complete product consumption records are missing'),
    'PRODUCT_USABLE_STOCK_UNAVAILABLE': ('该商品的可用量还需核对', 'Usable product stock needs checking'),
    'PRODUCT_FORECAST_UNAVAILABLE': ('暂时无法可靠估计该商品的耗尽日期', 'A reliable product depletion date is unavailable'),
    'STOCK_RISK_REQUIRES_REVIEW': ('部分库存的标签或保存条件需要核对', 'Review the label or storage conditions of some stock'),
    'PRODUCT_KIND_UNVERIFIED': ('请核对具体产品类型', 'Verify the product type'),
    'NO_APPLICABLE_SOURCE': ('暂时没有适用的公开依据', 'No applicable public source is available'),
    'KNOWLEDGE_CATALOG_UNAVAILABLE': ('公开资料暂时无法读取', 'Public reference material is temporarily unavailable'),
    'KNOWLEDGE_REFRESH_REQUIRED': ('公开资料需要更新后再核对', 'The public reference material needs refreshing'),
    'KNOWLEDGE_APPLICABILITY_UNCERTAIN': ('现有资料是否适用还需核对', 'The applicability of the reference needs checking'),
}


def status_text(value, english=False):
    return STATUS.get(value, STATUS['unknown'])[bool(english)]


def reason_text(code, english=False):
    return REASONS.get(code, ('部分依据还需核对', 'Some supporting evidence still needs checking'))[bool(english)]


def reason_lines(codes, english=False):
    return list(dict.fromkeys(reason_text(code, english) for code in codes))


def amount(value):
    return format(Decimal(str(value)), 'f').rstrip('0').rstrip('.') if '.' in format(Decimal(str(value)), 'f') else format(Decimal(str(value)), 'f')


def requested_date_fields(text):
    opened = bool(re.search(r'开封|拆封|打开|\b(?:open|opened|opening|unsealed)\b', text, re.I))
    expiry = bool(re.search(r'标签日期|标示日期|到期|过期|有效期|保质期|\b(?:expiry|expires?|expiration|best.before|use.by)\b', text, re.I))
    return {'opened_at'} if opened and not expiry else {'label_expiry'} if expiry and not opened else {'opened_at', 'label_expiry'}


def object_lines(rows, reads, english=False, dates=None, detailed=False):
    """Group only the requested display fields; retain original facts unchanged."""
    from .language.render import unit
    if not set(reads) & {'quantity', 'location', 'dates'}:
        return []
    dates = {'opened_at', 'label_expiry'} if dates is None else dates
    grouped = OrderedDict()
    for row in rows:
        key = (row['name'], row['unit'], row['status'], row.get('location') if 'location' in reads else None,
               row.get('opened_at') if 'dates' in reads and 'opened_at' in dates else None,
               row.get('label_expiry') if 'dates' in reads and 'label_expiry' in dates else None)
        grouped[key] = grouped.get(key, Decimal(0)) + Decimal(str(row['quantity']))
    name_counts = {}
    for key in grouped:
        name_counts[key[0]] = name_counts.get(key[0], 0) + 1
    if reads == {'dates'} and len(grouped) > 3 and not detailed and all(key[2] == 'ACTIVE' for key in grouped):
        buckets = OrderedDict()
        for key in grouped:
            buckets.setdefault(key[:2], []).append(key)
        summaries = []
        for (name, u), keys in buckets.items():
            parts = []
            for index, field, zh, en in [(4, 'opened_at', '开封日期', 'opening date'), (5, 'label_expiry', '标签日期', 'label date')]:
                if field not in dates:
                    continue
                values = sorted({key[index] for key in keys if key[index]})
                if values:
                    parts.append((f'{en}: earliest {values[0]}, latest {values[-1]}' if len(values) > 1 else f'{en} {values[0]}') if english else
                                 f'{zh}最早{values[0]}，最晚{values[-1]}' if len(values) > 1 else f'{zh}{values[0]}')
                if any(not key[index] for key in keys):
                    parts.append((f'some {en}s are not recorded' if values else f'{en} not recorded') if english else
                                 f'部分物品还没登记{zh}' if values else f'还没登记{zh}')
            suffix = f' ({u})' if len(buckets) > 1 else ''
            summaries.append(name + suffix + (': ' if english else '：') + (', ' if english else '，').join(parts) + ('.' if english else '。'))
        return summaries
    result = []
    for (name, u, state, location, opened, expiry), count in grouped.items():
        parts = []
        if state != 'ACTIVE':
            parts.append({'FINISHED': ('已用完', 'used up'), 'DISCARDED': ('已丢弃', 'discarded'),
                          'REVERSED': ('已撤销', 'reversed')}.get(state, ('在库情况待核对', 'stock status needs checking'))[bool(english)])
        elif 'quantity' in reads:
            parts.append(f'{amount(count)} {unit(u, count)} in stock' if english else f'有{amount(count)}{u}')
        elif name_counts[name] > 1:
            parts.append(f'{amount(count)} {unit(u, count)}' if english else f'{amount(count)}{u}')
        if 'location' in reads:
            parts.append(f'location {location}' if english and location else 'location not recorded' if english
                         else f'放在{location}' if location else '还没登记存放位置')
        if 'dates' in reads:
            if 'opened_at' in dates:
                parts.append((f'opened on {opened}' if opened else 'opening date not recorded') if english else
                             f'开封日期{opened}' if opened else '还没登记开封日期')
            if 'label_expiry' in dates:
                parts.append((f'label date {expiry}' if expiry else 'label date not recorded') if english else
                             f'标签日期{expiry}' if expiry else '还没登记标签日期')
        if parts:
            # Keep the existing concise single-quantity wording.
            result.append((f'{name}: ' + ', '.join(parts) + '.') if english else
                          f'{name}{parts[0]}。' if len(parts) == 1 and parts[0].startswith('有') else f'{name}：' + '，'.join(parts) + '。')
    return result


def calculation_lines(value, english=False):
    from .language.render import unit
    lines = []
    for kind in ('risks', 'consumption_summary', 'forecast', 'recommendations', 'product_planning'):
        for row in value.get(kind) or []:
            product = row.get('product') or {}
            name = row.get('name') or product.get('name') or ('Selected item' if english else '所选物品')
            state = row.get('status') or row.get('level') or row.get('forecast_status') or 'unknown'
            u = row.get('unit') or row.get('inventory_unit') or product.get('base_unit')
            def quantity(n):
                return amount(n) + ((' ' + unit(u, n)) if english and u else u if u else '')
            parts = []
            if kind == 'consumption_summary':
                n = row.get('effective_quantity', row.get('total_consumed'))
                if n is not None:
                    parts.append(('Recorded consumption: ' if english else '已登记消耗') + quantity(n))
                parts.append(status_text(state, english))
                parts.append('Unrecorded consumption is not included' if english else '未登记的消耗不包含在内')
            elif kind == 'forecast' and state == 'estimated' and row.get('remaining_days') is not None:
                parts.append(f"About {amount(row['remaining_days'])} days remaining at recorded usage" if english else f"按已登记消耗估计还可用{amount(row['remaining_days'])}天")
                if row.get('reference_date'):
                    parts.append(('reference date ' if english else '参考日期') + str(row['reference_date']))
                if row.get('conditions'):
                    parts.append('Review the recorded assumptions in the details' if english and any('\u4e00' <= c <= '\u9fff' for c in row['conditions']) else row['conditions'])
            elif kind == 'recommendations' and state == 'suggested' and row.get('suggested_quantity') is not None:
                parts.append(('Suggested purchase: ' if english else '建议补购') + quantity(row['suggested_quantity']))
            else:
                parts.append(status_text(state, english))
            parts.extend(reason_lines(row.get('reason_codes', []), english))
            lines.append(name + (': ' if english else '：') + ('; ' if english else '；').join(dict.fromkeys(parts)) + ('.' if english else '。'))
    return list(dict.fromkeys(lines))
