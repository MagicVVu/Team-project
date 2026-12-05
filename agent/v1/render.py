"""Evidence-only Chinese summaries; numbers come from deterministic results."""
STATUS = {"complete":"记录完整", "insufficient_data":"记录不足", "needs_review":"需要核对",
    "no_recorded_consumption":"完整窗口内没有已登记的有效消耗", "current_zero":"当前登记库存为零",
    "covered":"库存与已确认待购已覆盖目标", "excluded":"不纳入自动采购"}
REASONS = {
    "STOCK_VERIFICATION_REQUIRED":"请先核对实际库存并登记核对时间",
    "STOCK_VERIFICATION_STALE":"库存核对记录已陈旧，请重新核对",
    "STOCK_VERIFICATION_FUTURE":"库存核对时间不可信，请纠正",
    "FEWER_THAN_14_COMPLETE_DAYS":"有效完整观察日不足14天",
    "TOO_FEW_CONSUMPTION_EVENTS_OR_DATES":"消耗事件或发生日期数量不足",
    "RECORDING_COMPLETENESS_UNKNOWN":"无法确认消费记录是否完整",
    "NO_COMPLETE_COVERAGE_DAYS":"没有可核验的完整记录日",
    "HISTORY_TRANSPORT_INCOMPLETE":"历史数据没有读取完整",
    "UNEXPLAINED_STOCKOUT_OR_ADJUSTMENT":"有未解释的断货或库存调整",
    "PENDING_INCOMPLETE":"待购清单没有读取完整",
    "USABLE_STOCK_REQUIRES_REVIEW":"可用库存或风险资料需要核对",
    "EXPLICIT_PURCHASE_PREFERENCES_REQUIRED":"请在业务设置中明确最低库存或采购周期",
    "MEDICINE_PROCUREMENT_OUT_OF_SCOPE":"药品不自动补货，请核对需求并咨询专业人员",
    "NO_RECORDED_CONSUMPTION":"窗口内没有已登记的有效消耗",
    "BUSINESS_PURCHASE_QUANTITY_INVALID":"建议数量不符合采购最多三位小数及范围限制，请核对偏好或明确包装容量，不会自动舍入",
    "RECORDED_TARGET_SHORTFALL":"登记库存及已确认待购尚未覆盖明确目标",
}
def reasons(codes):
    from conversation.presentation import reason_lines
    return "；".join(reason_lines(codes))


def consumption_text(summary):
    prefix = summary.name + "："
    if summary.status == "complete" and summary.observed_days > 0:
        prefix += f"{summary.observed_days}个完整观察日，"
        prefix += (f"登记有效消耗{summary.effective_quantity} {summary.unit}；" if summary.effective_quantity > 0
                   else "未登记到有效消费，不代表实际没有消耗；")
    else:
        prefix += "无法确认完整消费量；"
        if summary.effective_quantity > 0:
            prefix += f"可核验窗口内记录小计{summary.effective_quantity} {summary.unit}，不代表完整消费；"
    return prefix + STATUS.get(summary.status, '资料待核对') + "。" + reasons(summary.reason_codes)

def reply(result):
    if result.status not in {"answered","needs_confirmation"}:
        return result.reply
    if result.intent=="QUERY_CONSUMPTION" and result.consumption_summary:
        return "\n".join(consumption_text(s) for s in result.consumption_summary)+"\n只统计有效消耗，排除丢弃及已撤销记录。"
    if result.intent=="QUERY_FORECAST" and result.forecast and getattr(result, 'feedback', None) is None:
        return "\n".join(f.name+"："+(f"参考剩余{f.remaining_days}天，参考日期{f.reference_date}。"+f.conditions if f.status=="estimated" else STATUS.get(f.status,"需要核对")+"，暂时无法可靠估计耗尽日期。"+reasons(f.reason_codes)) for f in result.forecast)
    if result.intent=="SUGGEST_PURCHASE" and result.recommendations and result.draft is None:
        return "\n".join(r.name+"："+(f"建议补购{r.suggested_quantity} {r.unit}，依据"+("明确最低库存" if r.source=="minimum_stock" else "登记消耗与明确采购周期")+"。" if r.status=="suggested" else STATUS.get(r.status,"需要核对")+"。"+reasons(r.reason_codes)) for r in result.recommendations)
    return result.reply
