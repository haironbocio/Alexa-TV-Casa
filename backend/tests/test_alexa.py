from __future__ import annotations

import threading
from datetime import datetime, timezone
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from config import Settings
from main import create_app

SKILL_ID = "amzn1.ask.skill.11111111-2222-3333-4444-555555555555"
ALLOWED_USER = "amzn1.ask.account.AUTHORIZED_USER_01"
PAIRING_KEY = "alexa-test-pairing-key-0123456789abcdef"
ADMIN_KEY = "alexa-test-admin-key-fedcba9876543210"


def build_alexa_envelope(
    *,
    request_type: str = "IntentRequest",
    intent_name: str | None = None,
    slots: dict | None = None,
    session_new: bool = True,
    skill_id: str = SKILL_ID,
    user_id: str = ALLOWED_USER,
) -> dict:
    now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    req: dict = {
        "type": request_type,
        "requestId": "amzn1.echo-api.request.test-001",
        "timestamp": now_iso,
        "locale": "es-ES",
    }
    if request_type == "IntentRequest" and intent_name:
        req["intent"] = {
            "name": intent_name,
            "confirmationStatus": "NONE",
            "slots": slots or {},
        }

    return {
        "version": "1.0",
        "session": {
            "new": session_new,
            "sessionId": "amzn1.echo-api.session.test-001",
            "application": {"applicationId": skill_id},
            "user": {"userId": user_id},
        },
        "context": {
            "System": {
                "application": {"applicationId": skill_id},
                "user": {"userId": user_id},
                "device": {"deviceId": "amzn1.ask.device.test-echo-dot"},
            }
        },
        "request": req,
    }


def make_slot(name: str, value: str, canonical_id: str) -> dict:
    return {
        name: {
            "name": name,
            "value": value,
            "confirmationStatus": "NONE",
            "resolutions": {
                "resolutionsPerAuthority": [
                    {
                        "authority": "amzn1.er-authority.echo-sdk.test",
                        "status": {"code": "ER_SUCCESS_MATCH"},
                        "values": [{"value": {"name": value, "id": canonical_id}}],
                    }
                ]
            },
        }
    }


def test_alexa_rejects_unsigned_requests_when_verification_enabled(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "sig.db"),
        alexa_skill_id=SKILL_ID,
        alexa_verify_signature=True,
    )
    app = create_app(custom_settings=settings)
    with TestClient(app) as client:
        resp = client.post(
            "/api/alexa",
            json=build_alexa_envelope(request_type="LaunchRequest"),
        )
        assert resp.status_code == 400


def test_alexa_rejects_wrong_skill_id_and_unauthorized_user(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "auth.db"),
        alexa_skill_id=SKILL_ID,
        alexa_allowed_user_ids=ALLOWED_USER,
        alexa_verify_signature=False,
    )
    app = create_app(custom_settings=settings)
    with TestClient(app) as client:
        bad_skill = client.post(
            "/api/alexa",
            json=build_alexa_envelope(
                request_type="LaunchRequest",
                skill_id="amzn1.ask.skill.INTRUDER",
            ),
        )
        assert bad_skill.status_code == 403

        bad_user = client.post(
            "/api/alexa",
            json=build_alexa_envelope(
                request_type="LaunchRequest",
                user_id="amzn1.ask.account.INTRUDER",
            ),
        )
        assert bad_user.status_code == 403


def test_alexa_end_to_end_intents_with_live_tvbox_websocket(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "e2e.db"),
        alexa_skill_id=SKILL_ID,
        alexa_allowed_user_ids=ALLOWED_USER,
        alexa_verify_signature=False,
        command_timeout_seconds=3.0,
    )
    app = create_app(custom_settings=settings)

    with TestClient(app) as client:
        # 1. Registrar TV Box
        reg = client.post(
            "/api/register",
            headers={"X-Pairing-Key": PAIRING_KEY},
            json={"device_id": "tvr3-salon", "device_name": "TVR3 Box S", "sdk_int": 33},
        ).json()
        token = reg["device_token"]

        # 2. LaunchRequest abre sesión de control remoto en español
        launch = client.post(
            "/api/alexa",
            json=build_alexa_envelope(request_type="LaunchRequest"),
        )
        assert launch.status_code == 200
        launch_json = launch.json()
        assert "Control del televisor listo" in launch_json["response"]["outputSpeech"]["ssml"]
        assert launch_json["response"]["shouldEndSession"] is False

        # 3. Comando cuando el TV Box está desconectado -> respuesta honesta
        offline_resp = client.post(
            "/api/alexa",
            json=build_alexa_envelope(
                intent_name="LaunchAppIntent",
                slots=make_slot("app", "youtube", "YOUTUBE"),
                session_new=True,
            ),
        )
        assert offline_resp.status_code == 200
        assert "no está conectado" in offline_resp.json()["response"]["outputSpeech"]["ssml"]

        # 4. Conectar TV Box por WebSocket y probar LaunchApp, Volume, Navigation, System y Media
        with client.websocket_connect(
            "/ws/device/tvr3-salon",
            headers={"Authorization": f"Bearer {token}"},
        ) as ws:
            assert ws.receive_json()["type"] == "welcome"

            def invoke_alexa_and_ack(envelope: dict, ack_status: str, ack_ok: bool, ack_msg: str):
                holder: dict = {}

                def run_http():
                    r = client.post("/api/alexa", json=envelope)
                    holder["status_code"] = r.status_code
                    holder["body"] = r.json()

                t = threading.Thread(target=run_http)
                t.start()
                frame = ws.receive_json()
                ws.send_json(
                    {
                        "type": "ack",
                        "command_id": frame["command_id"],
                        "command": frame["command"],
                        "status": ack_status,
                        "success": ack_ok,
                        "message": ack_msg,
                    }
                )
                t.join(timeout=4.0)
                return frame["command"], holder["status_code"], holder["body"]

            # LaunchAppIntent -> OPEN_YOUTUBE
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="LaunchAppIntent",
                    slots=make_slot("app", "youtube", "YOUTUBE"),
                    session_new=True,
                ),
                "OK",
                True,
                "Abriendo YouTube",
            )
            assert cmd == "OPEN_YOUTUBE"
            assert code == 200
            assert "Abriendo YouTube en el televisor." in body["response"]["outputSpeech"]["ssml"]
            assert body["response"]["shouldEndSession"] is True

            # LaunchAppIntent -> OPEN_NETFLIX cuando NO está instalada
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="LaunchAppIntent",
                    slots=make_slot("app", "netflix", "NETFLIX"),
                    session_new=True,
                ),
                "APP_NOT_INSTALLED",
                False,
                "Netflix no está instalado en el TV Box",
            )
            assert cmd == "OPEN_NETFLIX"
            assert "Netflix no está instalado en el TV Box." in body["response"]["outputSpeech"]["ssml"]

            # VolumeIntent -> VOLUME_UP
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="VolumeIntent",
                    slots=make_slot("volumeAction", "sube", "UP"),
                    session_new=True,
                ),
                "OK",
                True,
                "Subiendo el volumen (60%)",
            )
            assert cmd == "VOLUME_UP"
            assert "Subiendo el volumen." in body["response"]["outputSpeech"]["ssml"]

            # NavigationIntent dentro de sesión abierta -> mantiene sesión activa
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="NavigationIntent",
                    slots=make_slot("direction", "selecciona", "SELECT"),
                    session_new=False,
                ),
                "OK",
                True,
                "Seleccionado",
            )
            assert cmd == "SELECT"
            assert "Seleccionado." in body["response"]["outputSpeech"]["ssml"]
            assert body["response"]["shouldEndSession"] is False

            # SystemIntent -> GO_HOME
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="SystemIntent",
                    slots=make_slot("systemAction", "inicio", "HOME"),
                    session_new=True,
                ),
                "OK",
                True,
                "Volviendo al inicio",
            )
            assert cmd == "GO_HOME"
            assert "Volviendo al inicio." in body["response"]["outputSpeech"]["ssml"]

            # AMAZON.PauseIntent -> PLAY_PAUSE
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="AMAZON.PauseIntent",
                    session_new=True,
                ),
                "OK",
                True,
                "Reproducción pausada",
            )
            assert cmd == "PLAY_PAUSE"
            assert "Reproducción pausada." in body["response"]["outputSpeech"]["ssml"]

            # LaunchAppIntent dinámico -> OPEN_APP (Kodi)
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="LaunchAppIntent",
                    slots=make_slot("app", "kodi", "KODI"),
                    session_new=True,
                ),
                "OK",
                True,
                "Abriendo Kodi en el televisor",
            )
            assert cmd == "OPEN_APP"
            assert "Abriendo Kodi en el televisor." in body["response"]["outputSpeech"]["ssml"]

            # CloseAppIntent específico -> CLOSE_APP (YouTube)
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="CloseAppIntent",
                    slots=make_slot("app", "youtube", "YOUTUBE"),
                    session_new=True,
                ),
                "OK",
                True,
                "Cerrando YouTube en el televisor",
            )
            assert cmd == "CLOSE_APP"
            assert "Cerrando YouTube en el televisor." in body["response"]["outputSpeech"]["ssml"]

            # CloseAppIntent actual -> CLOSE_CURRENT_APP
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="CloseAppIntent",
                    slots=make_slot("closeScope", "la aplicación", "CURRENT"),
                    session_new=True,
                ),
                "OK",
                True,
                "Cerrando la aplicación actual",
            )
            assert cmd == "CLOSE_CURRENT_APP"
            assert "Cerrando la aplicación actual." in body["response"]["outputSpeech"]["ssml"]

            # CloseAppIntent todas -> CLOSE_ALL_APPS
            cmd, code, body = invoke_alexa_and_ack(
                build_alexa_envelope(
                    intent_name="CloseAppIntent",
                    slots=make_slot("closeScope", "todas las aplicaciones", "ALL"),
                    session_new=True,
                ),
                "OK",
                True,
                "Cerrando las aplicaciones abiertas en el televisor",
            )
            assert cmd == "CLOSE_ALL_APPS"
            assert "Cerrando las aplicaciones abiertas en el televisor." in body["response"]["outputSpeech"]["ssml"]


def test_random_blessing_appended_only_on_success():
    from handlers.skill_handlers import build_speech_for_result

    ok_res = {"success": True, "status": "OK", "command": "OPEN_YOUTUBE", "message": "Abriendo YouTube"}
    with_blessing = build_speech_for_result(ok_res, "Abriendo YouTube en el televisor.", blessing_probability=1.0)
    assert "Abriendo YouTube en el televisor." in with_blessing
    assert "bendiciones" in with_blessing.lower()

    without_blessing = build_speech_for_result(ok_res, "Abriendo YouTube en el televisor.", blessing_probability=0.0)
    assert without_blessing == "Abriendo YouTube en el televisor."

    err_res = {"success": False, "status": "DEVICE_OFFLINE", "command": "OPEN_YOUTUBE"}
    err_speech = build_speech_for_result(err_res, "Abriendo YouTube en el televisor.", blessing_probability=1.0)
    assert "bendiciones" not in err_speech.lower()
