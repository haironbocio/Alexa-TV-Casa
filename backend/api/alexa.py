from __future__ import annotations

import asyncio
import json
import logging
import sys
from pathlib import Path
from typing import Any

from ask_sdk_webservice_support.verifier import VerificationException
from ask_sdk_webservice_support.webservice_handler import WebserviceSkillHandler
from fastapi import APIRouter, HTTPException, Request, status
from fastapi.responses import JSONResponse

# Importa los handlers oficiales desde alexa-skill/handlers/
PROJECT_ROOT = Path(__file__).resolve().parents[2]
ALEXA_SKILL_DIR = PROJECT_ROOT / "alexa-skill"
if str(ALEXA_SKILL_DIR) not in sys.path:
    sys.path.insert(0, str(ALEXA_SKILL_DIR))

from handlers.skill_handlers import UnauthorizedSkillRequestError, build_alexa_skill  # noqa: E402
from schemas import TvCommand  # noqa: E402

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api", tags=["alexa"])


@router.post("/alexa")
async def alexa_skill_webhook(request: Request) -> JSONResponse:
    """
    Endpoint oficial HTTPS para Amazon Alexa Custom Skill.
    1. Lee el cuerpo HTTP raw sin alterarlo (obligatorio para firma SHA-256).
    2. Verifica firma X.509, cadena de certificados de Amazon y ventana de 150s mediante
       ask-sdk-webservice-support (WebserviceSkillHandler).
    3. Valida ALEXA_SKILL_ID y allowlist opcional de usuarios.
    4. Despacha el comando al TV Box conectado por WebSocket y responde con el resultado real.
    """
    settings = request.app.state.settings
    command_service = request.app.state.command_service
    device_store = request.app.state.device_store

    headers = dict(request.headers)
    raw_body_bytes = await request.body()
    raw_body_str = raw_body_bytes.decode("utf-8")

    # En producción la verificación criptográfica de firma y timestamp nunca se desactiva.
    enforce_crypto = True if settings.app_env.lower() == "production" else settings.alexa_verify_signature
    main_loop = asyncio.get_running_loop()

    def dispatch_bridge(
        command_name: str,
        source: str,
        payload: dict[str, str] | None = None,
    ) -> dict[str, Any]:
        tv_command = TvCommand(command_name)
        future = asyncio.run_coroutine_threadsafe(
            command_service.execute_command(
                command=tv_command,
                source=source,
                payload=payload or {},
            ),
            main_loop,
        )
        response = future.result(timeout=settings.command_timeout_seconds + 1.5)
        return response.model_dump(mode="json")

    skill = build_alexa_skill(
        dispatch_command=dispatch_bridge,
        expected_skill_id=settings.alexa_skill_id,
        allowed_user_ids=settings.allowed_alexa_users,
    )
    webservice_handler = WebserviceSkillHandler(
        skill=skill,
        verify_signature=enforce_crypto,
        verify_timestamp=enforce_crypto,
    )

    try:
        response_payload = await asyncio.to_thread(
            webservice_handler.verify_request_and_dispatch,
            http_request_headers=headers,
            http_request_body=raw_body_str,
        )
        content = (
            response_payload
            if isinstance(response_payload, dict)
            else json.loads(response_payload)
        )
        return JSONResponse(content=content)
    except VerificationException as exc:
        logger.warning("Petición Alexa rechazada por firma/timestamp: %s", exc)
        device_store.add_log(
            event_type="alexa_security",
            source="Alexa",
            success=False,
            status="INVALID_SIGNATURE",
            message="Petición /api/alexa rechazada por verificación criptográfica.",
            detail=str(exc),
        )
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Verificación de firma/timestamp de Alexa fallida: {exc}",
        ) from exc
    except UnauthorizedSkillRequestError as exc:
        logger.warning("Petición Alexa no autorizada: %s", exc)
        device_store.add_log(
            event_type="alexa_security",
            source="Alexa",
            success=False,
            status="UNAUTHORIZED_SKILL",
            message=str(exc),
        )
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail=str(exc),
        ) from exc
    except Exception as exc:
        logger.exception("Error procesando webhook /api/alexa: %s", exc)
        device_store.add_log(
            event_type="alexa_error",
            source="Alexa",
            success=False,
            status="INTERNAL_ERROR",
            message="Error interno al procesar la petición de Alexa.",
            detail=f"{type(exc).__name__}: {exc}",
        )
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Error interno al procesar la petición de Alexa.",
        ) from exc
