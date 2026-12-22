from __future__ import annotations

import logging
import random
import unicodedata
from typing import Any, Callable

from ask_sdk_core.dispatch_components import (
    AbstractExceptionHandler,
    AbstractRequestHandler,
    AbstractRequestInterceptor,
)
from ask_sdk_core.handler_input import HandlerInput
from ask_sdk_core.skill_builder import SkillBuilder
from ask_sdk_core.utils import is_intent_name, is_request_type
from ask_sdk_model import Response, Slot

logger = logging.getLogger(__name__)

CommandBridge = Callable[[str, str, dict[str, str] | None], dict[str, Any]]


class UnauthorizedSkillRequestError(PermissionError):
    """Error lanzado cuando el Skill ID o el usuario de Alexa no están autorizados."""


def _normalize(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text.strip().lower())
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def resolve_slot_canonical_id(slot: Slot | None) -> str | None:
    """Obtiene el ID canónico resuelto por Alexa Entity Resolution o usa el valor raw normalizado."""
    if slot is None:
        return None

    resolutions = getattr(slot, "resolutions", None)
    authorities = getattr(resolutions, "resolutions_per_authority", None) or []
    for authority in authorities:
        status = getattr(authority, "status", None)
        code = getattr(getattr(status, "code", None), "value", None) or str(
            getattr(status, "code", "")
        )
        if "ER_SUCCESS_MATCH" in str(code):
            values = getattr(authority, "values", None) or []
            if values and getattr(values[0], "value", None):
                canonical_id = getattr(values[0].value, "id", None)
                if canonical_id:
                    return str(canonical_id).upper()
                canonical_name = getattr(values[0].value, "name", None)
                if canonical_name:
                    return _normalize(str(canonical_name)).upper()

    if slot.value:
        return _normalize(str(slot.value)).upper()
    return None


APP_SLOT_TO_COMMAND: dict[str, tuple[str, str]] = {
    "YOUTUBE": ("OPEN_YOUTUBE", "Abriendo YouTube en el televisor."),
    "YOU TUBE": ("OPEN_YOUTUBE", "Abriendo YouTube en el televisor."),
    "NETFLIX": ("OPEN_NETFLIX", "Abriendo Netflix en el televisor."),
    "DISNEY": ("OPEN_DISNEY", "Abriendo Disney Plus en el televisor."),
    "DISNEY PLUS": ("OPEN_DISNEY", "Abriendo Disney Plus en el televisor."),
    "DISNEY MAS": ("OPEN_DISNEY", "Abriendo Disney Plus en el televisor."),
    "PRIME_VIDEO": ("OPEN_PRIME_VIDEO", "Abriendo Prime Video en el televisor."),
    "PRIME VIDEO": ("OPEN_PRIME_VIDEO", "Abriendo Prime Video en el televisor."),
    "AMAZON PRIME": ("OPEN_PRIME_VIDEO", "Abriendo Prime Video en el televisor."),
    "PRIME": ("OPEN_PRIME_VIDEO", "Abriendo Prime Video en el televisor."),
    "SPOTIFY": ("OPEN_SPOTIFY", "Abriendo Spotify en el televisor."),
}

DYNAMIC_APP_LABELS: dict[str, str] = {
    "YOUTUBE": "YouTube",
    "YOU TUBE": "YouTube",
    "NETFLIX": "Netflix",
    "DISNEY": "Disney+",
    "DISNEY PLUS": "Disney+",
    "DISNEY MAS": "Disney+",
    "PRIME_VIDEO": "Prime Video",
    "PRIME VIDEO": "Prime Video",
    "AMAZON PRIME": "Prime Video",
    "PRIME": "Prime Video",
    "SPOTIFY": "Spotify",
    "KODI": "Kodi",
    "CHROME": "Chrome",
    "HBO_MAX": "Max",
    "TWITCH": "Twitch",
    "PLUTO_TV": "Pluto TV",
    "VIX": "ViX",
    "VLC": "VLC",
    "PARAMOUNT": "Paramount Plus",
    "CRUNCHYROLL": "Crunchyroll",
    "PLEX": "Plex",
    "TIKTOK": "TikTok",
    "MAGIS_TV": "Magis TV",
    "AIRSCREEN": "AirScreen",
    "YOUTV": "YouTV",
    "ZAPPTV": "ZappTV",
}

NAV_SLOT_TO_COMMAND: dict[str, tuple[str, str]] = {
    "UP": ("NAVIGATE_UP", "Arriba."),
    "SUBE": ("NAVIGATE_UP", "Arriba."),
    "ARRIBA": ("NAVIGATE_UP", "Arriba."),
    "DOWN": ("NAVIGATE_DOWN", "Abajo."),
    "BAJA": ("NAVIGATE_DOWN", "Abajo."),
    "ABAJO": ("NAVIGATE_DOWN", "Abajo."),
    "LEFT": ("NAVIGATE_LEFT", "A la izquierda."),
    "IZQUIERDA": ("NAVIGATE_LEFT", "A la izquierda."),
    "RIGHT": ("NAVIGATE_RIGHT", "A la derecha."),
    "DERECHA": ("NAVIGATE_RIGHT", "A la derecha."),
    "SELECT": ("SELECT", "Seleccionado."),
    "SELECCIONA": ("SELECT", "Seleccionado."),
    "OK": ("SELECT", "Seleccionado."),
    "ACEPTAR": ("SELECT", "Seleccionado."),
    "BACK": ("GO_BACK", "Volviendo atrás."),
    "ATRAS": ("GO_BACK", "Volviendo atrás."),
    "VUELVE ATRAS": ("GO_BACK", "Volviendo atrás."),
    "REGRESA": ("GO_BACK", "Volviendo atrás."),
}

VOLUME_SLOT_TO_COMMAND: dict[str, tuple[str, str]] = {
    "UP": ("VOLUME_UP", "Subiendo el volumen."),
    "SUBE": ("VOLUME_UP", "Subiendo el volumen."),
    "SUBIR": ("VOLUME_UP", "Subiendo el volumen."),
    "MAS": ("VOLUME_UP", "Subiendo el volumen."),
    "DOWN": ("VOLUME_DOWN", "Bajando el volumen."),
    "BAJA": ("VOLUME_DOWN", "Bajando el volumen."),
    "BAJAR": ("VOLUME_DOWN", "Bajando el volumen."),
    "MENOS": ("VOLUME_DOWN", "Bajando el volumen."),
    "MUTE": ("MUTE", "Cambiando el silencio del televisor."),
    "SILENCIA": ("MUTE", "Cambiando el silencio del televisor."),
    "SILENCIO": ("MUTE", "Cambiando el silencio del televisor."),
}

SYSTEM_SLOT_TO_COMMAND: dict[str, tuple[str, str]] = {
    "HOME": ("GO_HOME", "Volviendo al inicio."),
    "INICIO": ("GO_HOME", "Volviendo al inicio."),
    "MENU PRINCIPAL": ("GO_HOME", "Volviendo al inicio."),
    "SETTINGS": ("OPEN_SETTINGS", "Abriendo los ajustes del televisor."),
    "AJUSTES": ("OPEN_SETTINGS", "Abriendo los ajustes del televisor."),
    "CONFIGURACION": ("OPEN_SETTINGS", "Abriendo los ajustes del televisor."),
    "POWER_OFF": ("POWER_OFF", "Enviando solicitud de suspensión al televisor."),
    "APAGA": ("POWER_OFF", "Enviando solicitud de suspensión al televisor."),
    "SUSPENDE": ("POWER_OFF", "Enviando solicitud de suspensión al televisor."),
    "BLOQUEA": ("POWER_OFF", "Bloqueando la pantalla del televisor."),
}


BLESSING_PROBABILITY = 0.35
BLESSING_PHRASES = (
    "Bendiciones, muy bien.",
    "Muy bien, bendiciones.",
)


def maybe_append_blessing(speech: str, probability: float = BLESSING_PROBABILITY) -> str:
    """Agrega al azar 'Bendiciones, muy bien.' al final de respuestas exitosas."""
    clean = speech.strip()
    if not clean:
        return clean
    if not clean.endswith((".", "!", "?")):
        clean = f"{clean}."
    if probability > 0 and random.random() < probability:
        return f"{clean} {random.choice(BLESSING_PHRASES)}"
    return clean


def build_speech_for_result(
    result: dict[str, Any],
    default_success_speech: str,
    blessing_probability: float = BLESSING_PROBABILITY,
) -> str:
    """Construye respuestas naturales en español basadas en el resultado REAL del TV Box."""
    if result.get("success"):
        status = str(result.get("status", "OK")).upper()
        command = str(result.get("command", "")).upper()
        if status == "OK" and command in {
            "MUTE",
            "PLAY_PAUSE",
            "OPEN_APP",
            "CLOSE_APP",
            "CLOSE_CURRENT_APP",
            "CLOSE_ALL_APPS",
        }:
            real_msg = str(result.get("message", "")).strip()
            if real_msg:
                base = real_msg if real_msg.endswith(".") else f"{real_msg}."
                return maybe_append_blessing(base, probability=blessing_probability)
        return maybe_append_blessing(default_success_speech, probability=blessing_probability)

    status = str(result.get("status", "ERROR")).upper()
    if status == "DEVICE_OFFLINE":
        return "El televisor no está conectado en este momento. Comprueba que Alexa TV Controller esté activo."
    if status == "NO_DEVICE_REGISTERED":
        return "Todavía no hay ningún televisor registrado en el servidor."
    if status == "APP_NOT_INSTALLED":
        msg = str(result.get("message", "Esa aplicación no está instalada en el televisor.")).strip()
        return msg if msg.endswith(".") else f"{msg}."
    if status == "PERMISSION_MISSING":
        return "Falta activar un permiso en el televisor para ejecutar esa acción. Revisa la pestaña de permisos."
    if status == "UNSUPPORTED":
        msg = str(result.get("message", "Esta acción no está soportada en este televisor.")).strip()
        return msg if msg.endswith(".") else f"{msg}."
    if status == "TIMEOUT":
        return "El televisor tardó demasiado en responder. Inténtalo de nuevo."
    return "No pude completar ese comando en el televisor."


def _should_keep_session_open(handler_input: HandlerInput, force_keep: bool = False) -> bool:
    if force_keep:
        return True
    session = getattr(handler_input.request_envelope, "session", None)
    if session is None:
        return False
    return not bool(getattr(session, "new", True))


def _reply(handler_input: HandlerInput, speech: str, keep_open: bool) -> Response:
    builder = handler_input.response_builder.speak(speech)
    if keep_open:
        builder.ask("¿Qué más quieres hacer en el televisor?")
    else:
        builder.set_should_end_session(True)
    return builder.response


class SkillSecurityInterceptor(AbstractRequestInterceptor):
    """Valida Skill ID y allowlist opcional de cuentas Amazon autorizadas."""

    def __init__(self, expected_skill_id: str, allowed_user_ids: set[str]) -> None:
        self.expected_skill_id = expected_skill_id.strip()
        self.allowed_user_ids = {u.strip() for u in allowed_user_ids if u.strip()}

    def process(self, handler_input: HandlerInput) -> None:
        envelope = handler_input.request_envelope
        system_app_id = None
        if envelope.context and envelope.context.system and envelope.context.system.application:
            system_app_id = envelope.context.system.application.application_id
        elif envelope.session and envelope.session.application:
            system_app_id = envelope.session.application.application_id

        if self.expected_skill_id and system_app_id != self.expected_skill_id:
            raise UnauthorizedSkillRequestError("Skill ID no autorizado.")

        if self.allowed_user_ids:
            user_id = None
            if envelope.session and envelope.session.user:
                user_id = envelope.session.user.user_id
            elif envelope.context and envelope.context.system and envelope.context.system.user:
                user_id = envelope.context.system.user.user_id
            if not user_id or user_id not in self.allowed_user_ids:
                raise UnauthorizedSkillRequestError("Cuenta de usuario de Alexa no autorizada.")


class LaunchRequestHandler(AbstractRequestHandler):
    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_request_type("LaunchRequest")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        speech = (
            "Control del televisor listo. Puedes decir: abre YouTube, "
            "pon Kodi, cierra la aplicación, sube el volumen o vuelve al inicio."
        )
        return (
            handler_input.response_builder.speak(speech)
            .ask("¿Qué quieres hacer en el televisor?")
            .response
        )


class LaunchAppIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("LaunchAppIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        slots = handler_input.request_envelope.request.intent.slots or {}
        app_slot = slots.get("app")
        app_id = resolve_slot_canonical_id(app_slot)
        raw_spoken = (getattr(app_slot, "value", None) or "").strip()

        mapped = APP_SLOT_TO_COMMAND.get(app_id or "")
        if mapped is not None:
            command, success_speech = mapped
            result = self.dispatch_command(command, "Alexa", None)
            speech = build_speech_for_result(result, success_speech)
            return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))

        query_name = DYNAMIC_APP_LABELS.get(app_id or "", raw_spoken or (app_id or ""))
        if not query_name:
            return _reply(
                handler_input,
                "No escuché qué aplicación abrir. Puedes decir YouTube, Netflix, Disney Plus, Prime Video, Kodi, Chrome o Magis TV.",
                keep_open=True,
            )

        result = self.dispatch_command("OPEN_APP", "Alexa", {"app_name": query_name})
        speech = build_speech_for_result(result, f"Abriendo {query_name} en el televisor.")
        return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))


class CloseAppIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("CloseAppIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        slots = handler_input.request_envelope.request.intent.slots or {}
        scope_id = resolve_slot_canonical_id(slots.get("closeScope"))
        app_slot = slots.get("app")
        app_id = resolve_slot_canonical_id(app_slot)
        raw_spoken = (getattr(app_slot, "value", None) or "").strip()

        if scope_id in {"ALL", "TODAS", "TODO", "TODAS LAS APPS", "TODAS LAS APLICACIONES"}:
            result = self.dispatch_command("CLOSE_ALL_APPS", "Alexa", None)
            speech = build_speech_for_result(result, "Cerrando las aplicaciones abiertas en el televisor.")
            return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))

        if app_id or raw_spoken:
            query_name = DYNAMIC_APP_LABELS.get(app_id or "", raw_spoken or (app_id or ""))
            result = self.dispatch_command("CLOSE_APP", "Alexa", {"app_name": query_name})
            speech = build_speech_for_result(result, f"Cerrando {query_name} en el televisor.")
            return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))

        result = self.dispatch_command("CLOSE_CURRENT_APP", "Alexa", None)
        speech = build_speech_for_result(result, "Cerrando la aplicación actual.")
        return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))


class NavigationIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("NavigationIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        slots = handler_input.request_envelope.request.intent.slots or {}
        direction_id = resolve_slot_canonical_id(slots.get("direction"))
        mapped = NAV_SLOT_TO_COMMAND.get(direction_id or "")
        if mapped is None:
            return _reply(
                handler_input,
                "Puedes decir sube, baja, izquierda, derecha, selecciona o vuelve atrás.",
                keep_open=True,
            )

        command, success_speech = mapped
        result = self.dispatch_command(command, "Alexa", None)
        speech = build_speech_for_result(result, success_speech)
        return _reply(
            handler_input,
            speech,
            keep_open=_should_keep_session_open(handler_input, force_keep=False),
        )


class VolumeIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("VolumeIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        slots = handler_input.request_envelope.request.intent.slots or {}
        action_id = resolve_slot_canonical_id(slots.get("volumeAction") or slots.get("action"))
        mapped = VOLUME_SLOT_TO_COMMAND.get(action_id or "")
        if mapped is None:
            return _reply(
                handler_input,
                "Puedes decir sube el volumen, baja el volumen o silencia el televisor.",
                keep_open=True,
            )

        command, success_speech = mapped
        result = self.dispatch_command(command, "Alexa", None)
        speech = build_speech_for_result(result, success_speech)
        return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))


class SystemIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("SystemIntent")(handler_input) or is_intent_name(
            "AMAZON.NavigateHomeIntent"
        )(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        intent = handler_input.request_envelope.request.intent
        if intent.name == "AMAZON.NavigateHomeIntent":
            mapped = SYSTEM_SLOT_TO_COMMAND["HOME"]
        else:
            slots = intent.slots or {}
            action_id = resolve_slot_canonical_id(slots.get("systemAction") or slots.get("action"))
            mapped = SYSTEM_SLOT_TO_COMMAND.get(action_id or "")

        if mapped is None:
            return _reply(
                handler_input,
                "Puedes decir vuelve al inicio, abre los ajustes o suspende el televisor.",
                keep_open=True,
            )

        command, success_speech = mapped
        result = self.dispatch_command(command, "Alexa", None)
        speech = build_speech_for_result(result, success_speech)
        return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))


class MediaControlIntentHandler(AbstractRequestHandler):
    def __init__(self, dispatch_command: CommandBridge) -> None:
        self.dispatch_command = dispatch_command

    def can_handle(self, handler_input: HandlerInput) -> bool:
        return (
            is_intent_name("MediaControlIntent")(handler_input)
            or is_intent_name("AMAZON.PauseIntent")(handler_input)
            or is_intent_name("AMAZON.ResumeIntent")(handler_input)
        )

    def handle(self, handler_input: HandlerInput) -> Response:
        intent = handler_input.request_envelope.request.intent
        mode = "toggle"
        default_speech = "Listo."

        if intent.name == "AMAZON.PauseIntent":
            mode = "pause"
            default_speech = "Video pausado."
        elif intent.name == "AMAZON.ResumeIntent":
            mode = "play"
            default_speech = "Reproducción reanudada."
        else:
            slots = intent.slots or {}
            media_slot = slots.get("mediaAction")
            action_id = resolve_slot_canonical_id(media_slot) or ""
            raw = _normalize(getattr(media_slot, "value", None) or "")
            if action_id == "PAUSE" or any(w in raw for w in ("pausa", "deten")):
                mode = "pause"
                default_speech = "Video pausado."
            elif action_id == "PLAY" or any(w in raw for w in ("reproduce", "play", "continua", "reanuda")):
                mode = "play"
                default_speech = "Reproducción reanudada."
            elif action_id == "NEXT" or "siguiente" in raw:
                mode = "next"
                default_speech = "Siguiente video."
            elif action_id == "PREVIOUS" or "anterior" in raw:
                mode = "previous"
                default_speech = "Video anterior."

        result = self.dispatch_command("PLAY_PAUSE", "Alexa", {"mode": mode})
        speech = build_speech_for_result(result, default_speech)
        return _reply(handler_input, speech, keep_open=_should_keep_session_open(handler_input))


class HelpIntentHandler(AbstractRequestHandler):
    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("AMAZON.HelpIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        speech = (
            "Puedes pedirme abrir o cerrar aplicaciones como YouTube, Netflix, Disney Plus, "
            "Prime Video, Kodi, Chrome o Magis TV, cerrar todas las aplicaciones, "
            "subir o bajar el volumen, pausar, volver al inicio o abrir los ajustes."
        )
        return (
            handler_input.response_builder.speak(speech)
            .ask("¿Qué comando quieres enviar al televisor?")
            .response
        )


class CancelOrStopIntentHandler(AbstractRequestHandler):
    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("AMAZON.CancelIntent")(handler_input) or is_intent_name(
            "AMAZON.StopIntent"
        )(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        return (
            handler_input.response_builder.speak("Listo, hasta pronto.")
            .set_should_end_session(True)
            .response
        )


class FallbackIntentHandler(AbstractRequestHandler):
    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_intent_name("AMAZON.FallbackIntent")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        speech = (
            "No entendí ese comando para el televisor. "
            "Prueba con: abre YouTube, cierra la aplicación, sube el volumen o vuelve al inicio."
        )
        return (
            handler_input.response_builder.speak(speech)
            .ask("¿Qué quieres hacer en el televisor?")
            .response
        )


class SessionEndedRequestHandler(AbstractRequestHandler):
    def can_handle(self, handler_input: HandlerInput) -> bool:
        return is_request_type("SessionEndedRequest")(handler_input)

    def handle(self, handler_input: HandlerInput) -> Response:
        return handler_input.response_builder.response


class CatchAllExceptionHandler(AbstractExceptionHandler):
    def can_handle(self, handler_input: HandlerInput, exception: Exception) -> bool:
        return not isinstance(exception, UnauthorizedSkillRequestError)

    def handle(self, handler_input: HandlerInput, exception: Exception) -> Response:
        logger.exception("Error inesperado procesando petición de Alexa: %s", exception)
        return (
            handler_input.response_builder.speak(
                "Ocurrió un error al comunicarme con el televisor. Inténtalo de nuevo."
            )
            .set_should_end_session(True)
            .response
        )


def build_alexa_skill(
    *,
    dispatch_command: CommandBridge,
    expected_skill_id: str = "",
    allowed_user_ids: set[str] | None = None,
):
    sb = SkillBuilder()
    sb.add_global_request_interceptor(
        SkillSecurityInterceptor(
            expected_skill_id=expected_skill_id,
            allowed_user_ids=allowed_user_ids or set(),
        )
    )
    sb.add_request_handler(LaunchRequestHandler())
    sb.add_request_handler(LaunchAppIntentHandler(dispatch_command))
    sb.add_request_handler(CloseAppIntentHandler(dispatch_command))
    sb.add_request_handler(NavigationIntentHandler(dispatch_command))
    sb.add_request_handler(VolumeIntentHandler(dispatch_command))
    sb.add_request_handler(SystemIntentHandler(dispatch_command))
    sb.add_request_handler(MediaControlIntentHandler(dispatch_command))
    sb.add_request_handler(HelpIntentHandler())
    sb.add_request_handler(CancelOrStopIntentHandler())
    sb.add_request_handler(FallbackIntentHandler())
    sb.add_request_handler(SessionEndedRequestHandler())
    sb.add_exception_handler(CatchAllExceptionHandler())
    return sb.create()
