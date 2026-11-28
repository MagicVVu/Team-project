from datetime import timedelta
from time import monotonic

import httpx
import pytest
from fastapi.testclient import TestClient

from conversation.autonomous.app import create_app
from conversation.v15.advice import Manager
from conversation.v15.decisions import DecisionFacts, QUESTIONS, Router
from conversation.v15.knowledge import BY_ID, KnowledgeAgent, MAX_AGE, SEED_CHECKED, refresh, seed
from conversation.v15.schemas import KnowledgeQuery, Procurement
from jev.config import MODEL
from p0.domain import DomainError
from test_autonomous import Script, process, req
from test_conversation import NOW, SCOPE, run, service


def fixture(tmp_path):
    owner, _, reader = service()
    reader.data.items[0].batches[0].label_expiry = NOW.date() + timedelta(days=2)
    catalog = seed()
    for value in catalog.sources.values():
        value.checked_at = NOW
    path = tmp_path / "catalog.json"
    path.write_text(catalog.model_dump_json(), encoding="utf-8")
    knowledge = KnowledgeAgent(path)
    owner.inventory_model = "single-object-1"
    owner.v15_advisers = Manager(knowledge)
    return owner, reader, knowledge


def plan(kinds):
    return {"action": "resolve", "plan": {"speech_act": "question",
            "selector": {"name": "牛奶"}, "reads": [{"kind": kind} for kind in kinds]},
            "finish_after_resolve": True}


def test_specialists_share_scoped_facts_and_preserve_no_write(tmp_path):
    owner, reader, _ = fixture(tmp_path)
    owner.engine = Script([plan(["risk", "purchase"])])
    calls = []

    async def procure(scope, item):
        calls.append((scope, item))
        return Procurement(status="suggested", product_id="product-1", basis_version="basis-1",
                           item_version=reader.data.items[0].batches[0].version,
                           suggested_quantity="3", order_unit="盒", reason_codes=[])

    reader.v15_purchase_suggestion = procure
    text = "牛奶为什么要优先看，待购之后还需要补多少？"
    result = run(process(owner, req(text, v15_advice_enabled=True), SCOPE))
    assert result.status == "completed"
    advice = result.resolved.result["v15_advice"]
    assert advice["object_id"] == "b1" and advice["snapshot_version"] == reader.data.snapshot_id
    assert advice["knowledge"]["sources"][0]["id"] == "hunan-amr-packaged-food"
    assert advice["procurement"]["suggested_quantity"] == "3"
    assert advice["procurement"]["order_unit"] == "盒"
    assert calls == [(SCOPE, "b1")] and result.tool_reads == 3 and result.model_calls == 1
    assert "建议补购 3 盒" in result.reply and not result.resolved.result["draft"]
    assert not result.inventory_writes and not result.shopping_writes
    assert {"kind": "v15_advice", "result": {"v15_advice": advice}} in result.resolved.evidence


def test_specialists_reject_cross_scope_planning_before_returning_evidence(tmp_path):
    owner, reader, _ = fixture(tmp_path)
    owner.engine = Script([plan(["risk", "purchase"])])

    async def foreign(*args, **kwargs):
        return reader.data.model_copy(update={"scope": SCOPE.model_copy(update={"household_id": "other"})})

    reader.planning_context = foreign
    with pytest.raises(DomainError) as error:
        run(process(owner, req("牛奶的保存依据和补购量？", v15_advice_enabled=True), SCOPE))
    assert error.value.status == 403


def test_ordinary_named_count_uses_existing_fast_path_with_v15_enabled(tmp_path):
    from conversation.quantity_summary import InventorySummary
    owner, reader, _ = fixture(tmp_path)
    owner.engine = Script([])

    async def summary(scope, name):
        return InventorySummary(household_id=scope.household_id, query=name, checked_at=NOW,
            total_count=1, units={"盒": 1}, groups=[
            {"product_id": None, "name": None, "match_scope": "ungrouped", "count": 1, "units": {"盒": 1}}])

    reader.quantity_summary = summary
    result = run(process(owner, req("牛奶还剩多少", v15_advice_enabled=True), SCOPE))
    assert result.status == "completed" and result.model_calls == 0 and result.tool_reads == 1
    assert "v15_advice" not in result.resolved.result


def test_refresh_disallows_redirects_and_keeps_only_matching_official_documents(tmp_path):
    path = tmp_path / "sources.json"
    targets = []
    accepted = BY_ID["hunan-amr-packaged-food"]
    changed = BY_ID["fda-food-storage"]

    def respond(request):
        targets.append(str(request.url))
        if str(request.url) == accepted.url:
            return httpx.Response(200, text="<p>" + " ".join(accepted.anchors) + "</p>",
                                 headers={"Content-Type": "text/html; charset=utf-8"})
        if str(request.url) == changed.url:
            return httpx.Response(200, text="<p>new unrelated subject</p>", headers={"Content-Type": "text/html"})
        return httpx.Response(302, headers={"Location": "https://example.invalid/"})

    now = SEED_CHECKED + timedelta(days=3)
    failures = run(refresh(path, now, transport=httpx.MockTransport(respond)))
    assert set(targets) == {value.url for value in BY_ID.values()}
    assert failures[changed.id] == "SOURCE_CHANGED"
    knowledge = KnowledgeAgent(path)
    query = KnowledgeQuery(category="food", topic="storage", product_kind="packaged_food")
    reply = knowledge.retrieve(query, now)
    assert reply.sources[0].id == accepted.id and reply.sources[0].checked_at == now
    assert len(reply.sources[0].version) == 64
    assert knowledge.retrieve(query, now + MAX_AGE + timedelta(seconds=1)).status == "unavailable"
    assert knowledge.retrieve(query.model_copy(update={"locale": "en"}), now).status == "unavailable"


def test_knowledge_endpoint_is_service_authenticated_and_scope_bounded(tmp_path, monkeypatch):
    from test_conversation import Reader
    monkeypatch.setenv("AI_SERVICE_TOKEN", "synthetic-token")
    owner, _, knowledge = fixture(tmp_path)
    app = create_app(reader=Reader(), v15_knowledge=knowledge, now=owner.now)
    client = TestClient(app)
    body = {"category": "food", "topic": "opened", "product_kind": "packaged_food"}
    path = "/agent/v15/knowledge"
    assert client.post(path, json=body).status_code == 401
    headers = {"Authorization": "Bearer synthetic-token", "X-User-Id": SCOPE.user_id,
               "X-Household-Id": SCOPE.household_id}
    assert client.post(path, json=body, headers=headers).json()["sources"]
    wrong_kind = {**body, "product_kind": "cleaner"}
    assert client.post(path, json=wrong_kind, headers=headers).json()["status"] == "no_evidence"
    assert client.post(path, json={**body, "url": "https://example.invalid"}, headers=headers).status_code == 422


def test_jev_decision_nodes_validate_answers_and_share_two_attempt_limit():
    class Provider:
        source = "mock"

        async def ask(self, payload, trace):
            trace.attempted = True
            assert set(payload["state"]) == {"locale", "category", "topic", "missing_count", "source_count"}
            output = {}
            for name, question in payload["questions"].items():
                chosen, *other = question["criteria"]
                probability = .60 if name == "knowledge_relevance" else .95
                output[name] = {"type": "choice", "choice": chosen, "confidence": probability,
                    "probabilities": {chosen: probability, **{value: (1 - probability)/len(other) for value in other}}}
            return {"model": MODEL, "answers": output, "usage": {"input_tokens": 8, "output_tokens": 7}}

    traces = []
    choices = frozenset(QUESTIONS)
    session = Router(Provider(), choices).session(lambda attempt, value: traces.append((attempt, value)), monotonic()+10)
    facts = DecisionFacts(locale="zh-CN", category="food", topic="storage")
    assert run(session.decide(["risk_priority", "reminder_decision", "knowledge_relevance"], facts, monotonic)) == {
        "risk_priority": "HIGH", "reminder_decision": "ITEM"}
    assert run(session.decide(["purchase_decision"], facts, monotonic)) == {"purchase_decision": "SHOW"}
    assert run(session.decide(sorted(choices), facts, monotonic)) == {}
    assert len(traces) == 2 and all(attempt for attempt, _ in traces)


def test_discovery_only_queues_https_links_on_registered_hosts(tmp_path):
    import json
    import httpx
    from conversation.v15.knowledge import discover

    async def page(request):
        return httpx.Response(200, headers={"content-type": "text/html"}, text='''
            <a href="/review-new-storage-article">storage</a>
            <a href="https://example.invalid/injected">external</a>
            <a href="http://localhost/private">local</a>''')

    target = tmp_path / "review.json"
    assert run(discover(target, SEED_CHECKED, transport=httpx.MockTransport(page))) == 4
    candidates = json.loads(target.read_text(encoding="utf-8"))["candidates"]
    assert all(row["status"] == "pending_review" for row in candidates)
    assert all("example.invalid" not in row["url"] and "localhost" not in row["url"] for row in candidates)
