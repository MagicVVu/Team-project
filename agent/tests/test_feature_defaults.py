from fastapi.testclient import TestClient

from conversation.autonomous.app import create_app
from conversation.v15 import decisions
from test_conversation import NOW, service


def test_default_assistant_features_report_missing_jev_credential(monkeypatch):
    monkeypatch.setenv('AI_SERVICE_TOKEN', 'synthetic-feature-defaults')
    for key in ['JEV_MODE', 'V15_ADVICE_ENABLED', 'V15_JEV_NODES', 'TYPESAFE_API_KEY']:
        monkeypatch.delenv(key, raising=False)
    owner, _, reader = service()
    health = TestClient(create_app(engine=owner.engine, reader=reader, now=lambda: NOW)).get('/health').json()
    assert health['v15_advice'] and health['v15_knowledge']
    assert health['jev_mode'] == 'assist'
    assert not health['jev_configured']
    assert health['jev_status'] == 'not_configured'
    assert health['v15_jev_nodes'] == []


def test_jev_nodes_default_all_and_operator_can_disable(monkeypatch):
    monkeypatch.setenv('TYPESAFE_API_KEY', 'synthetic-config-test-only')
    monkeypatch.delenv('V15_JEV_NODES', raising=False)
    router = decisions.from_environment()
    assert router.enabled == frozenset(decisions.QUESTIONS)
    monkeypatch.setenv('V15_JEV_NODES', '')
    assert decisions.from_environment() is None


def test_explicit_rollback_keeps_optional_features_disabled(monkeypatch):
    monkeypatch.setenv('AI_SERVICE_TOKEN', 'synthetic-feature-defaults')
    monkeypatch.setenv('JEV_MODE', 'off')
    monkeypatch.setenv('V15_ADVICE_ENABLED', 'false')
    owner, _, reader = service()
    health = TestClient(create_app(engine=owner.engine, reader=reader, now=lambda: NOW)).get('/health').json()
    assert not health['v15_advice'] and not health['v15_knowledge']
    assert health['jev_mode'] == 'off' and health['jev_status'] == 'disabled'
