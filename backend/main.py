from __future__ import annotations

import logging
import sys
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse

# Permite ejecutar `python main.py` o `uvicorn main:app` directamente desde backend/
BACKEND_DIR = Path(__file__).resolve().parent
if str(BACKEND_DIR) not in sys.path:
    sys.path.insert(0, str(BACKEND_DIR))

from api.alexa import router as alexa_router
from api.oauth import router as oauth_router
from api.routes import router as api_router
from api.smart_home import router as smart_home_router
from api.ws import router as ws_router
from config import Settings, get_settings
from security.auth import InMemoryRateLimiter
from services.command_service import CommandService
from services.connection_manager import ConnectionManager
from services.device_store import DeviceStore
from services.update_service import AppUpdateService

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)s | %(name)s | %(message)s",
)


def create_app(custom_settings: Settings | None = None) -> FastAPI:
    settings = custom_settings or get_settings()

    app = FastAPI(
        title="Alexa Android TV Controller Backend",
        version="2.0.0",
        description="Backend seguro HTTPS + WebSocket (WSS) + OAuth 2.0 para controlar un TV Box Android vía Alexa Smart Home y Custom Skill.",
        docs_url="/docs" if settings.app_env == "development" else None,
        redoc_url=None,
    )

    device_store = DeviceStore(settings.resolved_db_path())
    connection_manager = ConnectionManager()
    command_service = CommandService(
        device_store=device_store,
        connection_manager=connection_manager,
        settings=settings,
    )
    update_service = AppUpdateService(settings=settings)
    rate_limiter = InMemoryRateLimiter(settings.rate_limit_per_minute)

    app.state.settings = settings
    app.state.device_store = device_store
    app.state.connection_manager = connection_manager
    app.state.command_service = command_service
    app.state.update_service = update_service
    app.state.rate_limiter = rate_limiter

    # Sobrescribe get_settings en dependencias cuando se inyecta configuración custom (ej. pytest)
    app.dependency_overrides[get_settings] = lambda: settings

    @app.middleware("http")
    async def security_and_rate_limit_middleware(request: Request, call_next):
        if request.url.path.startswith("/api/") or request.url.path.startswith("/oauth/"):
            client_host = request.client.host if request.client else "unknown"
            try:
                rate_limiter.check(client_host)
            except HTTPException as exc:
                return JSONResponse(
                    status_code=exc.status_code,
                    content={"detail": exc.detail},
                )

        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Cache-Control"] = "no-store"
        return response

    @app.get("/health", tags=["health"])
    async def healthcheck() -> dict[str, str]:
        return {"status": "ok"}

    app.include_router(api_router)
    app.include_router(alexa_router)
    app.include_router(oauth_router)
    app.include_router(smart_home_router)
    app.include_router(ws_router)
    return app


app = create_app()

if __name__ == "__main__":
    import uvicorn

    cfg = get_settings()
    uvicorn.run("main:app", host=cfg.host, port=cfg.port, reload=cfg.app_env == "development")
