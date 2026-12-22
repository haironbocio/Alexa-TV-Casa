from __future__ import annotations

import threading
import time
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from fastapi.testclient import TestClient

from config import Settings
from main import create_app


def _build_smart_home_client(tmp_path: Path) -> TestClient:
    settings = Settings(
        app_env="test",
        admin_api_key="test-admin-key-super-secret",
        pairing_secret="test-pairing-secret-super-secret",
        database_path=str(tmp_path / "smart_home_test.db"),
        command_timeout_seconds=3.0,
        oauth_client_id="test-alexa-client",
        oauth_client_secret="test-alexa-secret",
        oauth_login_password="mi-clave-oauth-segura",
        lambda_shared_secret="test-lambda-secret-1234",
        smart_home_device_name="Televisor Sala",
    )
    app = create_app(settings)
    return TestClient(app)


def _complete_oauth_flow(client: TestClient) -> tuple[str, str]:
    redirect_uri = "https://pitangui.amazon.com/api/skill/link/M123456789"
    form_resp = client.get(
        "/oauth/authorize",
        params={
            "client_id": "test-alexa-client",
            "redirect_uri": redirect_uri,
            "response_type": "code",
            "state": "xyz-state-99",
            "scope": "tv:control",
        },
    )
    assert form_resp.status_code == 200
    assert "Alexa TV Controller" in form_resp.text

    post_resp = client.post(
        "/oauth/authorize",
        data={
            "client_id": "test-alexa-client",
            "redirect_uri": redirect_uri,
            "state": "xyz-state-99",
            "scope": "tv:control",
            "password": "mi-clave-oauth-segura",
        },
        follow_redirects=False,
    )
    assert post_resp.status_code == 302
    location = post_resp.headers["location"]
    parsed = urlparse(location)
    qs = parse_qs(parsed.query)
    assert qs["state"][0] == "xyz-state-99"
    code = qs["code"][0]

    tok_resp = client.post(
        "/oauth/token",
        data={
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": redirect_uri,
            "client_id": "test-alexa-client",
            "client_secret": "test-alexa-secret",
        },
    )
    assert tok_resp.status_code == 200
    payload = tok_resp.json()
    assert payload["token_type"] == "Bearer"
    return payload["access_token"], payload["refresh_token"]


def test_oauth_rejects_untrusted_redirect_and_bad_password(tmp_path: Path) -> None:
    client = _build_smart_home_client(tmp_path)

    bad_redirect = client.get(
        "/oauth/authorize",
        params={
            "client_id": "test-alexa-client",
            "redirect_uri": "https://evil.example.com/steal",
            "response_type": "code",
        },
    )
    assert bad_redirect.status_code == 400

    bad_pass = client.post(
        "/oauth/authorize",
        data={
            "client_id": "test-alexa-client",
            "redirect_uri": "https://pitangui.amazon.com/api/skill/link/M123",
            "state": "abc",
            "password": "wrong-password",
        },
        follow_redirects=False,
    )
    assert bad_pass.status_code == 401


def test_oauth_refresh_token_rotation(tmp_path: Path) -> None:
    client = _build_smart_home_client(tmp_path)
    _, refresh_token = _complete_oauth_flow(client)

    rotated = client.post(
        "/oauth/token",
        data={
            "grant_type": "refresh_token",
            "refresh_token": refresh_token,
            "client_id": "test-alexa-client",
            "client_secret": "test-alexa-secret",
        },
    )
    assert rotated.status_code == 200
    data = rotated.json()
    assert data["access_token"]
    assert data["refresh_token"] != refresh_token

    # El refresh token antiguo ya no sirve tras la rotación
    reused = client.post(
        "/oauth/token",
        data={
            "grant_type": "refresh_token",
            "refresh_token": refresh_token,
            "client_id": "test-alexa-client",
            "client_secret": "test-alexa-secret",
        },
    )
    assert reused.status_code == 400


def test_smart_home_discovery_and_natural_directives_end_to_end(tmp_path: Path) -> None:
    client = _build_smart_home_client(tmp_path)
    access_token, _ = _complete_oauth_flow(client)
    lambda_headers = {"X-Lambda-Secret": "test-lambda-secret-1234"}

    # 1. Registrar TV Box
    reg = client.post(
        "/api/register",
        headers={"X-Pairing-Key": "test-pairing-secret-super-secret"},
        json={
            "device_id": "tvbox-living-01",
            "device_name": "TV Box Sala",
            "android_version": "13",
            "sdk_int": 29,
            "local_ip": "10.0.0.244",
            "app_version": "2.0.0",
        },
    )
    assert reg.status_code == 201
    device_token = reg.json()["device_token"]

    # 2. Alexa.Discovery
    disc = client.post(
        "/api/smart-home",
        headers=lambda_headers,
        json={
            "directive": {
                "header": {
                    "namespace": "Alexa.Discovery",
                    "name": "Discover",
                    "payloadVersion": "3",
                    "messageId": "m-disc-1",
                },
                "payload": {"scope": {"type": "BearerToken", "token": access_token}},
            }
        },
    )
    assert disc.status_code == 200
    endpoints = disc.json()["event"]["payload"]["endpoints"]
    assert len(endpoints) == 1
    assert endpoints[0]["endpointId"] == "tvbox-living-01"
    interfaces = {cap["interface"] for cap in endpoints[0]["capabilities"]}
    assert {
        "Alexa.Launcher",
        "Alexa.RemoteVideoPlayer",
        "Alexa.KeypadController",
        "Alexa.PlaybackController",
        "Alexa.Speaker",
        "Alexa.PowerController",
    }.issubset(interfaces)

    # 3. Directivas con TV Box desconectado devuelven ENDPOINT_UNREACHABLE (sin simular éxito)
    offline = client.post(
        "/api/smart-home",
        headers=lambda_headers,
        json={
            "directive": {
                "header": {
                    "namespace": "Alexa.Launcher",
                    "name": "LaunchTarget",
                    "payloadVersion": "3",
                    "messageId": "m-off-1",
                    "correlationToken": "corr-off",
                },
                "endpoint": {
                    "endpointId": "tvbox-living-01",
                    "scope": {"type": "BearerToken", "token": access_token},
                },
                "payload": {"identifier": "amzn1.alexa-ask-target.app.70045", "name": "YouTube"},
            }
        },
    )
    assert offline.status_code == 200
    assert offline.json()["event"]["header"]["name"] == "ErrorResponse"
    assert offline.json()["event"]["payload"]["type"] == "ENDPOINT_UNREACHABLE"

    # 4. Conectar TV Box simulado por WebSocket y verificar 5 tipos de directivas naturales
    received_commands: list[tuple[str, dict]] = []

    with client.websocket_connect(
        "/ws/device/tvbox-living-01",
        headers={"Authorization": f"Bearer {device_token}"},
    ) as ws:
        welcome = ws.receive_json()
        assert welcome["type"] == "welcome"

        def worker_ack() -> None:
            for _ in range(5):
                frame = ws.receive_json()
                assert frame["type"] == "command"
                received_commands.append((frame["command"], frame.get("payload", {})))
                ws.send_json(
                    {
                        "type": "ack",
                        "command_id": frame["command_id"],
                        "command": frame["command"],
                        "status": "OK",
                        "success": True,
                        "message": "OK",
                    }
                )

        t = threading.Thread(target=worker_ack, daemon=True)
        t.start()
        time.sleep(0.05)

        directives = [
            # A) "Alexa, abre YouTube"
            {
                "header": {"namespace": "Alexa.Launcher", "name": "LaunchTarget", "correlationToken": "c1"},
                "endpoint": {"endpointId": "tvbox-living-01", "scope": {"type": "BearerToken", "token": access_token}},
                "payload": {"name": "YouTube"},
            },
            # B) "Alexa, pon Shakira en YouTube"
            {
                "header": {"namespace": "Alexa.RemoteVideoPlayer", "name": "SearchAndPlay", "correlationToken": "c2"},
                "endpoint": {"endpointId": "tvbox-living-01", "scope": {"type": "BearerToken", "token": access_token}},
                "payload": {
                    "entities": [
                        {"type": "Video", "value": "Shakira"},
                        {"type": "App", "value": "YouTube"},
                    ]
                },
            },
            # C) "Alexa, baja" (KeypadController)
            {
                "header": {"namespace": "Alexa.KeypadController", "name": "SendKeystroke", "correlationToken": "c3"},
                "endpoint": {"endpointId": "tvbox-living-01", "scope": {"type": "BearerToken", "token": access_token}},
                "payload": {"keystroke": "DOWN"},
            },
            # D) "Alexa, pausa" (PlaybackController)
            {
                "header": {"namespace": "Alexa.PlaybackController", "name": "Pause", "correlationToken": "c4"},
                "endpoint": {"endpointId": "tvbox-living-01", "scope": {"type": "BearerToken", "token": access_token}},
                "payload": {},
            },
            # E) "Alexa, pon volumen al 70" (Speaker)
            {
                "header": {"namespace": "Alexa.Speaker", "name": "SetVolume", "correlationToken": "c5"},
                "endpoint": {"endpointId": "tvbox-living-01", "scope": {"type": "BearerToken", "token": access_token}},
                "payload": {"volume": 70},
            },
        ]

        for d in directives:
            resp = client.post("/api/smart-home", headers=lambda_headers, json={"directive": d})
            assert resp.status_code == 200
            assert resp.json()["event"]["header"]["name"] == "Response"

        t.join(timeout=3.0)

    assert received_commands == [
        ("OPEN_YOUTUBE", {}),
        ("SEARCH_AND_PLAY", {"query": "Shakira", "app": "YouTube"}),
        ("NAVIGATE_DOWN", {}),
        ("PLAY_PAUSE", {"mode": "pause"}),
        ("SET_VOLUME", {"level": "70"}),
    ]


def test_extract_video_search_params_handles_multi_entity_alexa_payloads() -> None:
    from api.smart_home import _extract_video_search_params

    # Caso real capturado de Echo Dot: múltiples candidatos Video + MediaType TV_SHOW en Disney+
    loki_payload = {
        "entities": [
            {"type": "Video", "value": "Loki"},
            {"type": "Video", "value": "Creando Loki"},
            {"type": "Video", "value": "Unidos: Creando Loki Temporada 2"},
            {"type": "Video", "value": "La buena, el malo y Loki"},
            {"type": "MediaType", "value": "TV_SHOW"},
            {"type": "App", "value": "Disney+"},
        ]
    }
    assert _extract_video_search_params(loki_payload) == ("Loki", "Disney+")

    # Caso real: búsqueda de Infinity War en Disney+ con transcripción y varios candidatos
    infinity_payload = {
        "entities": [
            {"type": "Video", "value": "Avengers: Endgame"},
            {"type": "Video", "value": "Avengers: Infinity War"},
            {"type": "MediaType", "value": "MOVIE"},
            {"type": "App", "value": "Disney+"},
        ],
        "searchText": {"transcribed": "busca infinity war en disney"},
    }
    assert _extract_video_search_params(infinity_payload) == ("Avengers: Infinity War", "Disney+")

    # Caso real YouTube: Amazon sugiere películas parecidas, pero searchText tiene lo que pidió el usuario
    youtube_payload = {
        "entities": [
            {"type": "Video", "value": "La casa de empeños"},
            {"type": "Video", "value": "La casa de la pradera"},
            {"type": "Video", "value": "La casa de Alofoke: El after party"},
            {"type": "App", "value": "YouTube"},
        ],
        "searchText": {"transcribed": "pon la casa de alofoke en youtube"},
    }
    assert _extract_video_search_params(youtube_payload) == ("la casa de alofoke", "YouTube")

    # Caso sin entidades Video, solo franquicia/actor o búsqueda libre
    free_payload = {
        "entities": [
            {"type": "MediaType", "value": "MOVIE"},
            {"type": "App", "value": "Disney+"},
        ],
        "searchText": {"transcribed": "pon la película intensamente en disney plus"},
    }
    assert _extract_video_search_params(free_payload) == ("intensamente", "Disney+")

    # Casos reales capturados en Railway sin preposición "en" ("eternals disney", "rápidos y furiosos youtube película")
    assert _extract_video_search_params({
        "entities": [{"type": "App", "value": "Disney+"}],
        "searchText": {"transcribed": "eternals disney"},
    }) == ("eternals", "Disney+")

    assert _extract_video_search_params({
        "entities": [{"type": "App", "value": "Disney+"}],
        "searchText": {"transcribed": "infinity war disney"},
    }) == ("infinity war", "Disney+")

    assert _extract_video_search_params({
        "entities": [{"type": "App", "value": "YouTube"}],
        "searchText": {"transcribed": "rápidos y furiosos youtube película"},
    }) == ("rápidos y furiosos", "YouTube")

    assert _extract_video_search_params({
        "entities": [{"type": "App", "value": "YouTube"}],
        "searchText": {"transcribed": "cristiana youtube música"},
    }) == ("cristiana música", "YouTube")
