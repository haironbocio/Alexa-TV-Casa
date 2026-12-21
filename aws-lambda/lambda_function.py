"""
Puente AWS Lambda ligero (sin dependencias externas, Python 3.12 stdlib)
para conectar una Alexa Smart Home / Entertainment Skill con el backend FastAPI en Railway.

Variables de entorno requeridas en AWS Lambda:
- BACKEND_BASE_URL: https://alexa-tv-casa-production.up.railway.app
- LAMBDA_SHARED_SECRET: el mismo valor configurado en Railway (LAMBDA_SHARED_SECRET)
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
import uuid


def _error_response(event: dict, error_type: str, message: str) -> dict:
    directive = event.get("directive") or {}
    header = directive.get("header") or {}
    endpoint = directive.get("endpoint") or {}
    resp_header = {
        "namespace": "Alexa",
        "name": "ErrorResponse",
        "messageId": str(uuid.uuid4()),
        "payloadVersion": "3",
    }
    if header.get("correlationToken"):
        resp_header["correlationToken"] = header["correlationToken"]
    out = {
        "event": {
            "header": resp_header,
            "payload": {"type": error_type, "message": message},
        }
    }
    if endpoint.get("endpointId"):
        out["event"]["endpoint"] = {"endpointId": endpoint["endpointId"]}
    return out


def lambda_handler(event: dict, context) -> dict:
    base_url = os.environ.get("BACKEND_BASE_URL", "").strip().rstrip("/")
    shared_secret = os.environ.get("LAMBDA_SHARED_SECRET", "").strip()

    if not base_url or not shared_secret:
        return _error_response(
            event,
            "INTERNAL_ERROR",
            "Faltan BACKEND_BASE_URL o LAMBDA_SHARED_SECRET en las variables de AWS Lambda.",
        )

    url = f"{base_url}/api/smart-home"
    payload_bytes = json.dumps(event).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=payload_bytes,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Lambda-Secret": shared_secret,
            "User-Agent": "AlexaTVController-LambdaBridge/2.0",
        },
    )

    try:
        with urllib.request.urlopen(req, timeout=7.0) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(body)
            if "event" in parsed:
                return parsed
        except Exception:
            pass
        return _error_response(
            event,
            "BRIDGE_UNAVAILABLE" if exc.code >= 500 else "INVALID_AUTHORIZATION_CREDENTIAL",
            f"Backend devolvió HTTP {exc.code}: {body[:200]}",
        )
    except Exception as exc:
        return _error_response(
            event,
            "ENDPOINT_UNREACHABLE",
            f"No se pudo contactar al backend: {exc}",
        )
