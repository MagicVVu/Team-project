"""Conversational expression without treating ordinary advice as stock evidence."""
import json
import re


def json_object(value):
    if isinstance(value, str):
        value = value.strip()
        if value.startswith('```') and value.endswith('```'):
            value = re.sub(r'^```(?:json)?\s*', '', value, flags=re.I)[:-3].strip()
        value = json.loads(value)
    if not isinstance(value, dict):
        raise ValueError('Expected a JSON object')
    if set(value) == {'decision'} and isinstance(value['decision'], dict):
        value = value['decision']
    return value


def prose(value, context=None):
    if not isinstance(value, str) or not value.strip() or len(value) > 800:
        return None
    # Numbers, locations and verbs in advice are not registered household facts.
    # Only direct unsupported business/receipt assertions require a rewrite.
    for line in re.split(r'[。！？\n]|(?<=[.!?])\s+', value):
        if re.search(r'尚未|还没有|没有执行|不会替你|不代表|并未|not (?:yet |been )?|nothing has|haven.t|hasn.t', line, re.I):
            continue
        if re.search(r'(?:已经|已|替你|帮你|我把).{0,24}(?:写入了|登记了|加入了|移到了|丢弃了|扣减了|提交成功|执行成功|执行完成)|操作成功|办妥|\b(?:I|we) (?:have |already )?(?:added|moved|recorded|ordered|deleted|saved|executed)\b', line, re.I):
            return None
        if re.search(r'如果|假如|建议|可以|不妨|试着|通常|例如|比如|\b(?:if|could|consider|suggest|for example|you can)\b', line, re.I):
            continue
        if re.search(r'(?:当前库存|你的库存).{0,12}(?:有|剩|是|为空)|(?:你家|你们家|家里).{0,8}(?:有|剩).{0,4}[\d一二两三四五六七八九十]+\s*(?:盒|瓶|包|袋|个|件|份)|(?:还剩|库存为|登记数量)|\b(?:your inventory|your stock)\s+(?:contains?|has|is|are|shows?|holds?)\b|\b(?:you|we) (?:currently )?have\s+(?:\d|milk|eggs)', line, re.I):
            return None
        if re.search(r'(?:牛奶|鸡蛋|这盒|这件|该物品).{0,8}(?:在冰箱|在厨房|已过期|能吃|安全)|\b(?:safe to eat|this item expires)\b', line, re.I):
            return None
    return value.strip()


def explicit_steps(text, allow_shared=False):
    """Recover explicitly repeated instructions without rewriting their clauses."""
    clauses = [value.strip(' ，,；;') for value in re.split(r'然后|同时|另外|\band then\b|\bthen\b|\band\b', text, flags=re.I)]
    verb = r'新增|添加|记录|移动|移到|开封|消耗|丢弃|加入|\b(?:add|record|move|open|consume|discard)\b'
    if 2 <= len(clauses) <= 50 and all(clauses):
        first = re.search(verb, clauses[0], re.I)
        if first and (allow_shared or all(re.search(verb, value, re.I) for value in clauses)):
            shared = clauses[0][:first.end()]
            return [{'parts':[value]} if re.search(verb, value, re.I) else {'parts':[shared, value]} for value in clauses]
    return None


def template(value, facts):
    """Free connective language; business facts remain explicit references."""
    if not isinstance(value, str) or len(value) > 4000:
        raise ValueError('Invalid expression')
    ids = re.findall(r'\{\{fact:(f\d+)\}\}', value)
    if not ids or len(ids) != len(set(ids)) or not set(ids) <= set(facts):
        raise ValueError('Unknown or repeated fact reference')
    surrounding = re.sub(r'\{\{fact:f\d+\}\}', '', value)
    if surrounding.strip() and prose(surrounding) is None:
        raise ValueError('Unsupported business assertion')
    return re.sub(r'\{\{fact:(f\d+)\}\}', lambda match: facts[match[1]], value).strip()
