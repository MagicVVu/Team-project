"""V1.5-P4 household butler with visual extraction and scoped specialist advice."""
import os
from fastapi import Depends
from p0.schemas import Scope
from p2.knowledge import RuleCatalog
from p3.app import create_app as base_app
from v1.knowledge import HumanRuleCatalog
from ..p85.app import Profile as P85Profile
from ..planning import RemoteReader
from ..v15.advice import Manager as Adviser
from ..v15.decisions import from_environment as v15_decisions_from_environment
from ..v15.knowledge import KnowledgeAgent
from ..v15.schemas import Knowledge, KnowledgeQuery
from .schemas import RunRequest, RunResponse, PROTOCOL
from . import runner


class Profile(P85Profile):
    title = "Household V1.5-P4 multi-agent assistant"
    version = "1.5.4"
    health = {**P85Profile.health, 'assistant_language_protocol':'assistant-language-1','assistant_languages':['zh-CN','en'],
        "release_version":"V1.5-P4", "version":"1.5.4", "maintenance_release":"V1.5-P4",
        "media_protocol":"recognition-1",
        "audio_upload_supported":True, "media_upload_owner":"business_backend",
        "media_cloud_requires_capability":True,
        "inventory_quantity_summary": True,
        "conversation_dialogue_protocol":PROTOCOL,
        "dialogue_max_model_calls":None, "dialogue_deadline_seconds":60,
        "dialogue_work_seconds":58, "legacy_dialogue_max_model_calls":2,
        "autonomous_loop_protocol":PROTOCOL, "autonomous_fixed_call_limit":False,
        "inventory_model":"single-object-1","partial_object_operations":False}

    def __init__(self, jev_router=None, v15_knowledge=None, v15_decisions=None):
        self.jev_router = jev_router
        self.v15_knowledge = v15_knowledge
        self.v15_decisions = v15_decisions

    def install_routes(self, app, manager, scope):
        from media.provider import install as install_media
        install_media(app, scope)
        manager.inventory_model="single-object-1"
        manager.jev_router = self.jev_router
        manager.v15_advisers = Adviser(self.v15_knowledge) if self.v15_knowledge is not None else None
        manager.v15_decisions = self.v15_decisions
        P85Profile.install_routes(app, manager, scope)
        @app.post("/agent/dialogue/run", response_model=RunResponse)
        async def run(body: RunRequest, identity: Scope = Depends(scope)):
            return await runner.run(manager, body, identity)

        if self.v15_knowledge is not None:
            @app.post("/agent/v15/knowledge", response_model=Knowledge)
            def knowledge(body: KnowledgeQuery, identity: Scope = Depends(scope)):
                return self.v15_knowledge.retrieve(body, manager.now())


def create_app(*, jev_mode=None, jev_router=None, v15_knowledge=None, v15_decisions=None, **kwargs):
    mode = jev_mode if jev_mode is not None else os.getenv("JEV_MODE", "assist")
    if mode not in {"off", "assist"}:
        raise RuntimeError("JEV_MODE must be off or assist")
    if mode == "off":
        jev_router = None
    if mode == "assist" and jev_router is None:
        from jev.runtime import from_environment
        jev_router = from_environment(mode)
    if kwargs.get("reader") is None:
        if not all(os.getenv(k) for k in ("BACKEND_BASE_URL", "BACKEND_TOOL_TOKEN")):
            raise RuntimeError("Autonomous AI requires backend read configuration")
        kwargs["reader"] = RemoteReader(os.environ["BACKEND_BASE_URL"], os.environ["BACKEND_TOOL_TOKEN"])
    kwargs["catalog"] = HumanRuleCatalog.from_catalog(kwargs.get("catalog") or RuleCatalog.load(os.getenv("P2_RULES_PATH")))
    if v15_knowledge is None and os.getenv("V15_ADVICE_ENABLED", "true").lower() == "true":
        v15_knowledge = KnowledgeAgent()
    if v15_knowledge is not None and v15_decisions is None:
        v15_decisions = v15_decisions_from_environment()
    profile = Profile(jev_router, v15_knowledge, v15_decisions)
    jev_configured = jev_router is not None and bool(getattr(getattr(jev_router.provider, "config", None), "api_key", ""))
    profile.health = {**profile.health, "active_human_rule_count":len(kwargs["catalog"].list_rules()),
                      "jev_mode": "assist" if jev_router is not None else "off",
                      "jev_configured": jev_configured,
                      "jev_status": ("optional_enabled" if jev_configured else "not_configured") if jev_router is not None else "disabled",
                      "v15_advice": v15_knowledge is not None, "v15_knowledge": v15_knowledge is not None,
                      "v15_jev_nodes": sorted(v15_decisions.enabled) if v15_decisions else []}
    return base_app(profile=profile, **kwargs)
