from __future__ import annotations

import logging
import re
import unicodedata
import uuid
from typing import Any

from fastapi import APIRouter, Header, HTTPException, Request, status
from fastapi.responses import JSONResponse

from config import Settings
from schemas import TvCommand
from security.auth import constant_time_equals, hash_token
from services.device_store import utc_now_iso

logger = logging.getLogger(__name__)
router = APIRouter(prefix="/api", tags=["smart-home"])

# Mapeo oficial de targets de Alexa.Launcher -> comandos de Alexa TV Controller
LAUNCHER_NAME_TO_COMMAND: dict[str, tuple[TvCommand, dict[str, str]]] = {
    "youtube": (TvCommand.OPEN_YOUTUBE, {}),
    "you tube": (TvCommand.OPEN_YOUTUBE, {}),
    "netflix": (TvCommand.OPEN_NETFLIX, {}),
    "disney": (TvCommand.OPEN_DISNEY, {}),
    "disney plus": (TvCommand.OPEN_DISNEY, {}),
    "disney+": (TvCommand.OPEN_DISNEY, {}),
    "prime video": (TvCommand.OPEN_PRIME_VIDEO, {}),
    "amazon prime": (TvCommand.OPEN_PRIME_VIDEO, {}),
    "amazon prime video": (TvCommand.OPEN_PRIME_VIDEO, {}),
    "amazon video": (TvCommand.OPEN_PRIME_VIDEO, {}),
    "spotify": (TvCommand.OPEN_SPOTIFY, {}),
    "home": (TvCommand.GO_HOME, {}),
    "inicio": (TvCommand.GO_HOME, {}),
    "pantalla de inicio": (TvCommand.GO_HOME, {}),
    "settings": (TvCommand.OPEN_SETTINGS, {}),
    "ajustes": (TvCommand.OPEN_SETTINGS, {}),
    "configuracion": (TvCommand.OPEN_SETTINGS, {}),
    "configuración": (TvCommand.OPEN_SETTINGS, {}),
}

# IDs de catálogo conocidos de Amazon Alexa Entertainment (Alexa.Launcher)
LAUNCHER_ID_TO_COMMAND: dict[str, tuple[TvCommand, dict[str, str]]] = {
    "amzn1.alexa-ask-target.app.70045": (TvCommand.OPEN_YOUTUBE, {}),
    "amzn1.alexa-ask-target.app.36580": (TvCommand.OPEN_NETFLIX, {}),
    "amzn1.alexa-ask-target.app.91130": (TvCommand.OPEN_DISNEY, {}),
    "amzn1.alexa-ask-target.app.77328": (TvCommand.OPEN_PRIME_VIDEO, {}),
    "amzn1.alexa-ask-target.app.84546": (TvCommand.OPEN_SPOTIFY, {}),
    "amzn1.alexa-ask-target.shortcut.33122": (TvCommand.GO_HOME, {}),
    "amzn1.alexa-ask-target.shortcut.82117": (TvCommand.OPEN_SETTINGS, {}),
}

KEYPAD_TO_COMMAND: dict[str, TvCommand] = {
    "UP": TvCommand.NAVIGATE_UP,
    "DOWN": TvCommand.NAVIGATE_DOWN,
    "LEFT": TvCommand.NAVIGATE_LEFT,
    "RIGHT": TvCommand.NAVIGATE_RIGHT,
    "SELECT": TvCommand.SELECT,
    "PAGE_UP": TvCommand.NAVIGATE_UP,
    "PAGE_DOWN": TvCommand.NAVIGATE_DOWN,
    "INFO": TvCommand.GO_BACK,
    "MORE": TvCommand.OPEN_SETTINGS,
}


def _extract_oauth_token(directive: dict[str, Any]) -> str:
    endpoint_scope = (directive.get("endpoint") or {}).get("scope") or {}
    if endpoint_scope.get("token"):
        return str(endpoint_scope["token"])
    payload_scope = (directive.get("payload") or {}).get("scope") or {}
    if payload_scope.get("token"):
        return str(payload_scope["token"])
    return ""


def _build_error_response(
    *,
    correlation_token: str | None,
    endpoint_id: str | None,
    error_type: str,
    message: str,
) -> dict[str, Any]:
    header: dict[str, Any] = {
        "namespace": "Alexa",
        "name": "ErrorResponse",
        "messageId": str(uuid.uuid4()),
        "payloadVersion": "3",
    }
    if correlation_token:
        header["correlationToken"] = correlation_token
    event: dict[str, Any] = {
        "header": header,
        "payload": {
            "type": error_type,
            "message": message,
        },
    }
    if endpoint_id:
        event["endpoint"] = {"endpointId": endpoint_id}
    return {"event": event}


def _build_ok_response(
    *,
    correlation_token: str | None,
    endpoint_id: str,
    properties: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    header: dict[str, Any] = {
        "namespace": "Alexa",
        "name": "Response",
        "messageId": str(uuid.uuid4()),
        "payloadVersion": "3",
    }
    if correlation_token:
        header["correlationToken"] = correlation_token
    return {
        "context": {
            "properties": properties or [],
        },
        "event": {
            "header": header,
            "endpoint": {"endpointId": endpoint_id},
            "payload": {},
        },
    }


def _build_discovery_endpoint(device_id: str, friendly_name: str, model_desc: str) -> dict[str, Any]:
    return {
        "endpointId": device_id,
        "manufacturerName": "Alexa TV Controller",
        "friendlyName": friendly_name,
        "description": model_desc,
        "displayCategories": ["TV"],
        "capabilities": [
            {"type": "AlexaInterface", "interface": "Alexa", "version": "3"},
            {
                "type": "AlexaInterface",
                "interface": "Alexa.PowerController",
                "version": "3",
                "properties": {
                    "supported": [{"name": "powerState"}],
                    "proactivelyReported": False,
                    "retrievable": False,
                },
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.Speaker",
                "version": "3",
                "properties": {
                    "supported": [{"name": "volume"}, {"name": "muted"}],
                    "proactivelyReported": False,
                    "retrievable": False,
                },
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.PlaybackController",
                "version": "3",
                "supportedOperations": [
                    "Play",
                    "Pause",
                    "Stop",
                    "FastForward",
                    "Rewind",
                    "Next",
                    "Previous",
                    "StartOver",
                ],
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.PlaybackStateReporter",
                "version": "3",
                "properties": {
                    "supported": [{"name": "playbackState"}],
                    "proactivelyReported": False,
                    "retrievable": True,
                },
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.SeekController",
                "version": "3",
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.KeypadController",
                "version": "3",
                "keys": ["UP", "DOWN", "LEFT", "RIGHT", "SELECT", "PAGE_UP", "PAGE_DOWN", "INFO", "MORE"],
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.Launcher",
                "version": "3",
                "configurations": {
                    "catalogs": [
                        {"type": "ALEXA_VIDEO", "sourceId": "ALEXA_VIDEO"}
                    ]
                },
            },
            {
                "type": "AlexaInterface",
                "interface": "Alexa.RemoteVideoPlayer",
                "version": "3",
                "configurations": {
                    "catalogs": [
                        {"type": "ALEXA_VIDEO", "sourceId": "ALEXA_VIDEO"}
                    ]
                },
            },
        ],
    }


_TRAILING_APP_OR_DEVICE_RE = re.compile(
    r"\s+\b(?:en|por|de|desde)\s+(?:el\s+|la\s+)?"
    r"(?:youtube|you\s+tube|netflix|disney\s*\+|disney\s+plus|disney\s+m[aá]s|disney|"
    r"prime\s+video|amazon\s+prime(?:\s+video)?|spotify|"
    r"televisor(?:\s+android)?|tele|tv(?:\s+box)?|android\s+tv)\b.*$",
    re.IGNORECASE,
)
_STANDALONE_APP_TOKEN_RE = re.compile(
    r"\b(?:youtube|you\s+tube|netflix|disney\s*\+|disney\s+plus|disney\s+m[aá]s|disney|"
    r"prime\s+video|amazon\s+prime(?:\s+video)?|spotify|"
    r"televisor\s+android|android\s+tv)\b",
    re.IGNORECASE,
)
_TRAILING_MEDIA_NOUN_RE = re.compile(
    r"\s+\b(?:pel[ií]cula|pel[ií]culas|serie|series|tv_show|movie|v[ií]deo|v[ií]deos)\s*$",
    re.IGNORECASE,
)
_LEADING_FILLER_RE = re.compile(
    r"^(?:por\s+favor\s+)?(?:pon(?:me)?|reproduce|busca(?:me)?|quiero\s+ver|ver|abre)\s+"
    r"(?:(?:la\s+serie|la\s+pel[ií]cula|el\s+programa|el\s+v[ií]deo|un\s+v[ií]deo|v[ií]deos)\s+(?:de\s+)?)?",
    re.IGNORECASE,
)


def _norm_compare(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text.strip().lower())
    plain = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return re.sub(r"[^a-z0-9\s]", " ", plain).strip()


def _clean_transcribed_query(raw: str) -> str:
    text = raw.strip()
    if not text:
        return ""
    text = _TRAILING_APP_OR_DEVICE_RE.sub("", text).strip()
    text = _LEADING_FILLER_RE.sub("", text).strip()
    # Amazon suele enviar "eternals disney" o "rápidos y furiosos youtube película" sin la preposición "en"
    stripped_app = _STANDALONE_APP_TOKEN_RE.sub(" ", text)
    stripped_app = re.sub(r"\s+", " ", stripped_app).strip(" .,?¿!¡+")
    if stripped_app:
        text = stripped_app
    stripped_noun = _TRAILING_MEDIA_NOUN_RE.sub("", text).strip(" .,?¿!¡+")
    if stripped_noun:
        text = stripped_noun
    text = re.sub(r"\s+", " ", text).strip(" .,?¿!¡")
    return text


def _extract_video_search_params(payload: dict[str, Any]) -> tuple[str, str]:
    """
    Extrae (query, app_hint) limpio desde una directiva Alexa.RemoteVideoPlayer
    (SearchAndPlay o SearchAndDisplayResults).

    Amazon Alexa suele enviar múltiples entidades Video candidatas ordenadas por
    relevancia junto con MediaType (ej. TV_SHOW, MOVIE). Nunca debemos concatenar
    todos los candidatos ni incluir MediaType en la búsqueda.
    """
    entities = payload.get("entities") or []
    app_hint = ""
    video_candidates: list[str] = []
    secondary_candidates: list[str] = []

    for entity in entities:
        if not isinstance(entity, dict):
            continue
        etype = str(entity.get("type", "")).strip().lower()
        value = str(entity.get("value", "")).strip()
        if not value:
            continue
        if etype == "app":
            if not app_hint:
                app_hint = value
        elif etype == "video":
            if value not in video_candidates:
                video_candidates.append(value)
        elif etype in {
            "franchise",
            "channel",
            "character",
            "actor",
            "sport",
            "event",
            "league",
            "team",
            "genre",
        }:
            if value not in secondary_candidates:
                secondary_candidates.append(value)
        # Se ignora explícitamente MediaType (TV_SHOW, MOVIE), Season, Episode sueltos

    search_text = payload.get("searchText") or {}
    transcribed_raw = str(search_text.get("transcribed", "")).strip()
    cleaned_transcribed = _clean_transcribed_query(transcribed_raw)

    app_norm = _norm_compare(app_hint)
    is_youtube = app_norm in {"", "youtube", "you tube", "yt"}

    # Para YouTube preferimos la transcripción limpia del usuario si existe, ya que
    # el catálogo ALEXA_VIDEO de Amazon suele inventar películas/series parecidas
    # en lugar del video/canal real de YouTube.
    if is_youtube and cleaned_transcribed:
        return cleaned_transcribed, app_hint

    # Si tenemos transcripción limpia y candidatos de catálogo (ej. Disney+, Netflix),
    # elegimos el candidato que realmente coincide con lo dicho por el usuario.
    if cleaned_transcribed and video_candidates:
        t_norm = _norm_compare(cleaned_transcribed)
        for cand in video_candidates:
            c_norm = _norm_compare(cand)
            if t_norm == c_norm or (len(t_norm) >= 3 and t_norm in c_norm):
                return cand, app_hint
        return cleaned_transcribed, app_hint

    if video_candidates:
        return video_candidates[0], app_hint

    if cleaned_transcribed:
        return cleaned_transcribed, app_hint

    if secondary_candidates:
        return secondary_candidates[0], app_hint

    return transcribed_raw, app_hint


@router.post("/smart-home")
async def alexa_smart_home_endpoint(
    request: Request,
    x_lambda_secret: str | None = Header(default=None, alias="X-Lambda-Secret"),
) -> JSONResponse:
    """
    Receptor oficial de directivas Alexa Smart Home / Entertainment Skill v3
    reenviadas por la función puente AWS Lambda.
    Permite comandos naturales sin rutinas ni nombre de invocación:
    - "Alexa, abre YouTube" (Alexa.Launcher)
    - "Alexa, pon Shakira en YouTube" / "busca Avengers en Disney" (Alexa.RemoteVideoPlayer)
    - "Alexa, pausa / adelanta / retrocede" (Alexa.PlaybackController)
    - "Alexa, arriba / abajo / selecciona" (Alexa.KeypadController)
    - "Alexa, sube el volumen / silencia" (Alexa.Speaker)
    """
    settings: Settings = request.app.state.settings
    device_store = request.app.state.device_store
    command_service = request.app.state.command_service

    expected_lambda_secret = settings.lambda_shared_secret.strip()
    if expected_lambda_secret:
        if not x_lambda_secret or not constant_time_equals(x_lambda_secret.strip(), expected_lambda_secret):
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="X-Lambda-Secret inválido o ausente.",
            )
    elif settings.app_env.lower() == "production":
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="LAMBDA_SHARED_SECRET no está configurado en producción.",
        )

    body = await request.json()
    directive = body.get("directive")
    if not isinstance(directive, dict):
        return JSONResponse(
            content=_build_error_response(
                correlation_token=None,
                endpoint_id=None,
                error_type="INVALID_DIRECTIVE",
                message="Falta el objeto directive en la solicitud Smart Home.",
            )
        )

    header = directive.get("header") or {}
    namespace = str(header.get("namespace", ""))
    name = str(header.get("name", ""))
    correlation_token = header.get("correlationToken")
    endpoint = directive.get("endpoint") or {}
    endpoint_id = str(endpoint.get("endpointId", "")).strip()
    payload = directive.get("payload") or {}

    # Validación OAuth 2.0 Bearer token enviado por Amazon Alexa
    oauth_token = _extract_oauth_token(directive)
    token_state = device_store.validate_oauth_access_token(hash_token(oauth_token)) if oauth_token else "INVALID"
    if token_state != "VALID":
        err_type = (
            "EXPIRED_AUTHORIZATION_CREDENTIAL"
            if token_state == "EXPIRED"
            else "INVALID_AUTHORIZATION_CREDENTIAL"
        )
        return JSONResponse(
            content=_build_error_response(
                correlation_token=correlation_token,
                endpoint_id=endpoint_id or None,
                error_type=err_type,
                message="Token OAuth de Alexa inválido o expirado.",
            )
        )

    # 1. Alexa.Discovery
    if namespace == "Alexa.Discovery" and name == "Discover":
        devices = device_store.list_devices()
        endpoints: list[dict[str, Any]] = []
        if devices:
            generic_names = {"", "adt-3", "tvr3 box s", "tv box", "smart tv pro", "android tv"}
            for idx, dev in enumerate(devices):
                raw_name = str(dev.get("device_name") or "").strip()
                if len(devices) == 1:
                    friendly = (
                        raw_name
                        if raw_name.lower() not in generic_names
                        else settings.smart_home_device_name
                    )
                else:
                    if raw_name.lower() not in generic_names:
                        friendly = raw_name
                    elif idx == 0:
                        friendly = settings.smart_home_device_name
                    else:
                        friendly = f"Televisor {idx + 1}"
                desc = f"Android TV ({raw_name or 'TV'}) controlado por Alexa TV Controller"
                endpoints.append(_build_discovery_endpoint(dev["device_id"], friendly, desc))
        else:
            endpoints.append(
                _build_discovery_endpoint(
                    "tvbox-default",
                    settings.smart_home_device_name,
                    "Android TV Box controlado por Alexa TV Controller (pendiente de registro en la app)",
                )
            )
        device_store.add_log(
            event_type="smart_home",
            source="Alexa Smart Home",
            success=True,
            status="DISCOVERED",
            message=f"Descubrimiento completado: {len(endpoints)} dispositivo(s) reportados a Alexa.",
        )
        return JSONResponse(
            content={
                "event": {
                    "header": {
                        "namespace": "Alexa.Discovery",
                        "name": "Discover.Response",
                        "payloadVersion": "3",
                        "messageId": str(uuid.uuid4()),
                    },
                    "payload": {"endpoints": endpoints},
                }
            }
        )

    # 1b. Alexa.ReportState (permite que Alexa conozca estado de reproducción y energía)
    if namespace == "Alexa" and name == "ReportState":
        now_iso = utc_now_iso()
        playback_state = getattr(request.app.state, "last_playback_state", "PLAYING")
        return JSONResponse(
            content={
                "context": {
                    "properties": [
                        {
                            "namespace": "Alexa.PlaybackStateReporter",
                            "name": "playbackState",
                            "value": {"state": playback_state},
                            "timeOfSample": now_iso,
                            "uncertaintyInMilliseconds": 1000,
                        }
                    ]
                },
                "event": {
                    "header": {
                        "namespace": "Alexa",
                        "name": "StateReport",
                        "messageId": str(uuid.uuid4()),
                        "correlationToken": correlation_token,
                        "payloadVersion": "3",
                    },
                    "endpoint": {"endpointId": endpoint_id or "tvbox-default"},
                    "payload": {},
                },
            }
        )

    # Resolvemos device_id real (si endpoint_id era tvbox-default, usamos el primero conectado/registrado)
    target_device_id = None if endpoint_id in {"", "tvbox-default"} else endpoint_id
    tv_command: TvCommand | None = None
    cmd_payload: dict[str, str] = {}
    context_props: list[dict[str, Any]] = []

    # 2. Alexa.Launcher ("Alexa, abre YouTube / Netflix / Disney / Inicio / Ajustes")
    if namespace == "Alexa.Launcher" and name == "LaunchTarget":
        identifier = str(payload.get("identifier", "")).strip()
        target_name = str(payload.get("name", "")).strip()
        if identifier in LAUNCHER_ID_TO_COMMAND:
            tv_command, cmd_payload = LAUNCHER_ID_TO_COMMAND[identifier]
        else:
            mapped = LAUNCHER_NAME_TO_COMMAND.get(target_name.lower())
            if mapped is not None:
                tv_command, cmd_payload = mapped
            elif target_name:
                tv_command = TvCommand.OPEN_APP
                cmd_payload = {"app_name": target_name}

    # 3. Alexa.RemoteVideoPlayer ("Alexa, pon X en YouTube" / "busca Y en Netflix")
    elif namespace == "Alexa.RemoteVideoPlayer" and name in {"SearchAndPlay", "SearchAndDisplayResults"}:
        query, app_hint = _extract_video_search_params(payload)
        if not query and app_hint:
            mapped = LAUNCHER_NAME_TO_COMMAND.get(app_hint.lower())
            if mapped is not None:
                tv_command, cmd_payload = mapped
            else:
                tv_command = TvCommand.OPEN_APP
                cmd_payload = {"app_name": app_hint}
        elif query:
            tv_command = TvCommand.SEARCH_AND_PLAY if name == "SearchAndPlay" else TvCommand.SEARCH_CONTENT
            cmd_payload = {"query": query}
            if app_hint:
                cmd_payload["app"] = app_hint

    # 4. Alexa.KeypadController ("Alexa, arriba / abajo / izquierda / derecha / selecciona")
    elif namespace == "Alexa.KeypadController" and name == "SendKeystroke":
        keystroke = str(payload.get("keystroke", "")).strip().upper()
        tv_command = KEYPAD_TO_COMMAND.get(keystroke)

    # 5. Alexa.PlaybackController ("Alexa, pausa / reproduce / continúa / detén / siguiente / anterior / adelanta / retrocede")
    elif namespace == "Alexa.PlaybackController":
        now_iso = utc_now_iso()
        reported_state: str | None = None
        if name in {"Play", "Resume"}:
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "play"}
            reported_state = "PLAYING"
        elif name == "Pause":
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "pause"}
            reported_state = "PAUSED"
        elif name == "Stop":
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "stop"}
            reported_state = "STOPPED"
        elif name == "Next":
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "next"}
            reported_state = "PLAYING"
        elif name == "Previous":
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "previous"}
            reported_state = "PLAYING"
        elif name == "StartOver":
            tv_command = TvCommand.PLAY_PAUSE
            cmd_payload = {"mode": "start_over"}
            reported_state = "PLAYING"
        elif name == "FastForward":
            tv_command = TvCommand.FAST_FORWARD
            reported_state = "PLAYING"
        elif name == "Rewind":
            tv_command = TvCommand.REWIND
            reported_state = "PLAYING"

        if reported_state is not None:
            request.app.state.last_playback_state = reported_state
            context_props.append(
                {
                    "namespace": "Alexa.PlaybackStateReporter",
                    "name": "playbackState",
                    "value": {"state": reported_state},
                    "timeOfSample": now_iso,
                    "uncertaintyInMilliseconds": 500,
                }
            )

    # 5b. Alexa.SeekController ("Alexa, adelanta 30 segundos / retrocede 1 minuto")
    elif namespace == "Alexa.SeekController" and name == "AdjustSeekPosition":
        delta_ms = int(payload.get("deltaPositionMilliseconds", 30_000))
        tv_command = TvCommand.FAST_FORWARD if delta_ms >= 0 else TvCommand.REWIND
        cmd_payload = {"delta_ms": str(abs(delta_ms))}

    # 6. Alexa.Speaker ("Alexa, sube el volumen / baja el volumen / pon volumen al 50 / silencia")
    elif namespace == "Alexa.Speaker":
        now_iso = utc_now_iso()
        if name == "SetVolume":
            vol = max(0, min(100, int(payload.get("volume", 50))))
            tv_command = TvCommand.SET_VOLUME
            cmd_payload = {"level": str(vol)}
            context_props.append(
                {
                    "namespace": "Alexa.Speaker",
                    "name": "volume",
                    "value": vol,
                    "timeOfSample": now_iso,
                    "uncertaintyInMilliseconds": 500,
                }
            )
        elif name == "AdjustVolume":
            delta = int(payload.get("volume", 10))
            steps = max(1, min(4, abs(delta) // 7 or 1))
            tv_command = TvCommand.VOLUME_UP if delta >= 0 else TvCommand.VOLUME_DOWN
            cmd_payload = {"steps": str(steps)}
        elif name == "SetMute":
            muted = bool(payload.get("mute", True))
            tv_command = TvCommand.MUTE
            cmd_payload = {"muted": "true" if muted else "false"}
            context_props.append(
                {
                    "namespace": "Alexa.Speaker",
                    "name": "muted",
                    "value": muted,
                    "timeOfSample": now_iso,
                    "uncertaintyInMilliseconds": 500,
                }
            )

    # 7. Alexa.PowerController
    elif namespace == "Alexa.PowerController":
        now_iso = utc_now_iso()
        if name == "TurnOff":
            tv_command = TvCommand.POWER_OFF
            context_props.append(
                {
                    "namespace": "Alexa.PowerController",
                    "name": "powerState",
                    "value": "OFF",
                    "timeOfSample": now_iso,
                    "uncertaintyInMilliseconds": 500,
                }
            )
        elif name == "TurnOn":
            tv_command = TvCommand.GO_HOME
            context_props.append(
                {
                    "namespace": "Alexa.PowerController",
                    "name": "powerState",
                    "value": "ON",
                    "timeOfSample": now_iso,
                    "uncertaintyInMilliseconds": 500,
                }
            )

    if tv_command is None:
        device_store.add_log(
            event_type="smart_home",
            source="Alexa Smart Home",
            success=False,
            status="UNSUPPORTED_DIRECTIVE",
            message=f"Directiva no soportada: {namespace}.{name}",
            detail=str(payload)[:300],
        )
        return JSONResponse(
            content=_build_error_response(
                correlation_token=correlation_token,
                endpoint_id=endpoint_id or "tvbox-default",
                error_type="INVALID_DIRECTIVE",
                message=f"Directiva no soportada: {namespace}.{name}",
            )
        )

    if tv_command == TvCommand.SEARCH_AND_PLAY:
        request.app.state.last_playback_state = "PLAYING"

    result = await command_service.execute_command(
        command=tv_command,
        device_id=target_device_id,
        source="Alexa Smart Home",
        payload=cmd_payload,
    )

    if not result.success:
        error_type = (
            "ENDPOINT_UNREACHABLE"
            if result.status in {"DEVICE_OFFLINE", "NO_DEVICE_REGISTERED", "TIMEOUT"}
            else "INTERNAL_ERROR"
        )
        return JSONResponse(
            content=_build_error_response(
                correlation_token=correlation_token,
                endpoint_id=endpoint_id or result.device_id or "tvbox-default",
                error_type=error_type,
                message=result.message,
            )
        )

    return JSONResponse(
        content=_build_ok_response(
            correlation_token=correlation_token,
            endpoint_id=endpoint_id or result.device_id,
            properties=context_props,
        )
    )
