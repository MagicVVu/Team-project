"""Mewstow V1.5-P4 household services and authenticated visual assistant gateway."""

import logging
import os

from fastapi import FastAPI, HTTPException
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError

from app.database import engine
from app.login_guard import LoginGuard
from app.app_access import AppKeyMiddleware
from app.assistant_language import LanguageMiddleware,current as current_locale,error_message
from starlette.exceptions import HTTPException as StarletteHTTPException
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from app.routers.auth import router as auth_router
from app.routers.households import router as household_router
from app.routers.ai_inventory import router as ai_inventory_router
from app.routers.agent_gateway import router as agent_gateway_router
from app.routers.shopping import router as shopping_router
from app.routers.inventory import router as inventory_router
from app.routers.draft_execution import router as draft_execution_router
from app.routers.conversation import router as conversation_router
from app.routers.planning import router as planning_router
from app.routers.planning_facts import router as planning_facts_router
from app.routers.assistant_reads import router as assistant_reads_router
from app.routers.products import router as products_router
from app.routers.session_memory import router as session_memory_router
from app.routers.reminders import router as reminders_router
from app.routers.v15_advice import router as v15_advice_router
from app.routers.work_plans import router as work_plans_router
from app.routers.media import router as media_router

logger = logging.getLogger(__name__)

app = FastAPI(
    title="MagicVVu API",
    description="Shared shopping and atomic purchase-to-stock; household-scoped read-only P1 gateway",
    version="1.5.4",
    docs_url="/docs" if os.getenv("MAGICVVU_ENABLE_DOCS", "false").lower() == "true" else None,
    redoc_url="/redoc" if os.getenv("MAGICVVU_ENABLE_DOCS", "false").lower() == "true" else None,
    openapi_url="/openapi.json" if os.getenv("MAGICVVU_ENABLE_DOCS", "false").lower() == "true" else None,
)
app.state.login_guard = LoginGuard()
app.add_middleware(AppKeyMiddleware)
app.add_middleware(LanguageMiddleware)


@app.exception_handler(StarletteHTTPException)
async def language_http_error(request,error):
    detail=error.detail
    if current_locale.get()=='en':
        code=detail.get('code','REQUEST_FAILED') if isinstance(detail,dict) else 'REQUEST_FAILED'
        detail={**detail,'message':error_message(code)} if isinstance(detail,dict) else {'code':code,'message':error_message(code)}
    return JSONResponse(status_code=error.status_code,content={'detail':detail},headers=error.headers)


@app.exception_handler(RequestValidationError)
async def language_validation_error(request,error):
    from fastapi.exception_handlers import request_validation_exception_handler
    if current_locale.get()=='en':return JSONResponse(status_code=422,content={'detail':{'code':'VALIDATION_ERROR','message':'Please check the input fields and supported language (en or zh-CN).'}})
    return await request_validation_exception_handler(request,error)
app.include_router(auth_router)
app.include_router(household_router)
app.include_router(ai_inventory_router)
app.include_router(agent_gateway_router)
app.include_router(shopping_router)
app.include_router(inventory_router)
app.include_router(draft_execution_router)
app.include_router(conversation_router)
app.include_router(planning_router)
app.include_router(planning_facts_router)
app.include_router(assistant_reads_router)
app.include_router(products_router)
app.include_router(session_memory_router)
app.include_router(reminders_router)
app.include_router(v15_advice_router)
app.include_router(work_plans_router)
app.include_router(media_router)
from app.services.media import install_cleanup
install_cleanup(app)


@app.get("/api/v1/health", tags=["System"])
def health_check() -> dict:
    return {"status": "ok", "service": "magicvvu-backend", "version": app.version,
            "maintenance_release": "V1.5-P4",
            "ai_adapter_release": "V1.5-P4",
            "isolated_test": os.getenv("ISOLATED_APP_TEST") == "yes"}


@app.get("/api/v1/ready", tags=["System"])
def readiness_check() -> dict[str, str]:
    try:
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
    except SQLAlchemyError:
        logger.exception("Database readiness query failed")
        raise HTTPException(status_code=503, detail="Database unavailable") from None
    return {"status": "ready", "database": "ok"}
