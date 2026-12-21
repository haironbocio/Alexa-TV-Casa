from __future__ import annotations

import hashlib
import json
import sqlite3
import threading
import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from config import Settings
from main import create_app

ADMIN_KEY = "test-admin-secret-key-0123456789abcdef"
PAIRING_KEY = "test-pairing-secret-key-fedcba9876543210"


@pytest.fixture()
def test_app(tmp_path: Path):
    releases_dir = tmp_path / "releases"
    releases_dir.mkdir(parents=True, exist_ok=True)
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "test.db"),
        releases_dir=str(releases_dir),
        public_base_url="https://tv.example.com",
        command_timeout_seconds=2.0,
        rate_limit_per_minute=200,
    )
    app = create_app(custom_settings=settings)
    return app, tmp_path


@pytest.fixture()
def client(test_app):
    app, _ = test_app
    with TestClient(app) as c:
        yield c


def register_sample_device(client: TestClient, device_id: str = "tvbox-tvr3-01") -> dict:
    resp = client.post(
        "/api/register",
        headers={"X-Pairing-Key": PAIRING_KEY},
        json={
            "device_id": device_id,
            "device_name": "TVR3 Box S Salón",
            "android_version": "13",
            "sdk_int": 33,
            "local_ip": "192.168.1.50",
            "app_version": "0.3.0",
        },
    )
    assert resp.status_code == 201, resp.text
    return resp.json()


def test_endpoints_reject_unauthenticated_requests(client: TestClient):
    assert client.get("/health").status_code == 200
    assert client.post("/api/register", json={"device_id": "tvbox-1234"}).status_code == 401
    assert client.post("/api/heartbeat", json={"device_id": "tvbox-1234"}).status_code == 401
    assert client.post("/api/command", json={"command": "OPEN_YOUTUBE"}).status_code == 401
    assert client.get("/api/status").status_code == 401
    assert client.get("/api/logs").status_code == 401
    assert client.get("/api/app/update-info").status_code == 401


def test_register_stores_only_token_hash_and_heartbeat_enforces_identity(test_app, client: TestClient):
    _, tmp_path = test_app
    reg = register_sample_device(client)
    token = reg["device_token"]
    assert len(token) >= 32

    # Verifica en SQLite que NO se guarda el token en texto plano
    conn = sqlite3.connect(str(tmp_path / "test.db"))
    stored_hash = conn.execute(
        "SELECT token_hash FROM devices WHERE device_id = ?;",
        ("tvbox-tvr3-01",),
    ).fetchone()[0]
    conn.close()
    assert stored_hash != token
    assert stored_hash == hashlib.sha256(token.encode("utf-8")).hexdigest()

    # Heartbeat válido
    hb_ok = client.post(
        "/api/heartbeat",
        headers={"Authorization": f"Bearer {token}"},
        json={
            "device_id": "tvbox-tvr3-01",
            "local_ip": "192.168.1.55",
            "android_version": "13",
            "sdk_int": 33,
            "app_version": "0.3.0",
            "permissions": {"accessibility": True, "draw_overlays": True},
        },
    )
    assert hb_ok.status_code == 200
    assert hb_ok.json()["ws_connected"] is False

    # Intento de suplantación de otro device_id
    hb_spoof = client.post(
        "/api/heartbeat",
        headers={"Authorization": f"Bearer {token}"},
        json={"device_id": "otro-dispositivo"},
    )
    assert hb_spoof.status_code == 403


def test_command_validation_and_offline_behavior(client: TestClient):
    register_sample_device(client)

    # Comando fuera de la lista blanca de 18 comandos
    invalid = client.post(
        "/api/command",
        headers={"Authorization": f"Bearer {ADMIN_KEY}"},
        json={"command": "EXEC_SHELL_CMD"},
    )
    assert invalid.status_code == 422

    # Dispositivo registrado pero sin conexión WebSocket
    offline = client.post(
        "/api/command",
        headers={"Authorization": f"Bearer {ADMIN_KEY}"},
        json={"command": "OPEN_YOUTUBE", "source": "Alexa"},
    )
    assert offline.status_code == 200
    body = offline.json()
    assert body["success"] is False
    assert body["status"] == "DEVICE_OFFLINE"


def test_websocket_auth_command_roundtrip_and_reconnection(client: TestClient):
    reg = register_sample_device(client)
    token = reg["device_token"]
    device_id = reg["device_id"]

    # WebSocket sin credenciales debe cerrarse con 4401
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect(f"/ws/device/{device_id}"):
            pass
    assert exc_info.value.code == 4401

    # Conexión autenticada + ejecución real de comando con ACK
    with client.websocket_connect(
        f"/ws/device/{device_id}",
        headers={"Authorization": f"Bearer {token}"},
    ) as ws:
        welcome = ws.receive_json()
        assert welcome["type"] == "welcome"
        assert welcome["device_id"] == device_id

        status_resp = client.get(
            "/api/status", headers={"Authorization": f"Bearer {ADMIN_KEY}"}
        )
        assert status_resp.status_code == 200
        assert status_resp.json()["connected_devices_count"] == 1

        api_result: dict = {}

        def send_cmd():
            r = client.post(
                "/api/command",
                headers={"Authorization": f"Bearer {ADMIN_KEY}"},
                json={"command": "OPEN_YOUTUBE", "source": "Alexa"},
            )
            api_result["status_code"] = r.status_code
            api_result["json"] = r.json()

        worker = threading.Thread(target=send_cmd)
        worker.start()

        frame = ws.receive_json()
        assert frame["type"] == "command"
        assert frame["command"] == "OPEN_YOUTUBE"

        ws.send_json(
            {
                "type": "ack",
                "command_id": frame["command_id"],
                "command": "OPEN_YOUTUBE",
                "status": "OK",
                "success": True,
                "message": "Abriendo YouTube en el televisor",
                "detail": "Intent lanzado para com.google.android.youtube.tv",
            }
        )
        worker.join(timeout=3.0)

        assert api_result["status_code"] == 200
        assert api_result["json"]["success"] is True
        assert api_result["json"]["status"] == "OK"

        # También propagación honesta de error real (ej. Netflix no instalado)
        api_err: dict = {}

        def send_missing_app():
            r = client.post(
                "/api/command",
                headers={"Authorization": f"Bearer {ADMIN_KEY}"},
                json={"command": "OPEN_NETFLIX", "source": "Alexa"},
            )
            api_err["json"] = r.json()

        worker2 = threading.Thread(target=send_missing_app)
        worker2.start()
        frame2 = ws.receive_json()
        ws.send_json(
            {
                "type": "ack",
                "command_id": frame2["command_id"],
                "command": "OPEN_NETFLIX",
                "status": "APP_NOT_INSTALLED",
                "success": False,
                "message": "Netflix no está instalado en el TV Box",
            }
        )
        worker2.join(timeout=3.0)
        assert api_err["json"]["success"] is False
        assert api_err["json"]["status"] == "APP_NOT_INSTALLED"

    # Tras cerrar el WebSocket, debe figurar desconectado
    time.sleep(0.05)
    after_disc = client.get(
        "/api/status", headers={"Authorization": f"Bearer {token}"}
    )
    assert after_disc.status_code == 200
    assert after_disc.json()["connected_devices_count"] == 0

    # Reconexión tras caída de red
    with client.websocket_connect(
        f"/ws/device/{device_id}",
        headers={"Authorization": f"Bearer {token}"},
    ) as ws2:
        assert ws2.receive_json()["type"] == "welcome"
        ws2.send_json({"type": "ping"})
        assert ws2.receive_json()["type"] == "pong"

    logs_resp = client.get(
        "/api/logs?limit=20", headers={"Authorization": f"Bearer {ADMIN_KEY}"}
    )
    assert logs_resp.status_code == 200
    assert logs_resp.json()["count"] >= 4


def test_app_update_manifest_and_secure_apk_download(test_app, client: TestClient):
    _, tmp_path = test_app
    reg = register_sample_device(client)
    token = reg["device_token"]

    releases_dir = tmp_path / "releases"
    apk_bytes = b"PK\x03\x04dummy-apk-content-for-sha256-test"
    apk_file = releases_dir / "alexa-tv-0.4.0.apk"
    apk_file.write_bytes(apk_bytes)
    expected_sha = hashlib.sha256(apk_bytes).hexdigest()

    (releases_dir / "latest.json").write_text(
        json.dumps(
            {
                "version_code": 2,
                "version_name": "0.4.0",
                "apk_filename": "alexa-tv-0.4.0.apk",
                "changelog": "Mejora de estabilidad en reconexión Wi-Fi.",
                "mandatory": False,
            }
        ),
        encoding="utf-8",
    )

    manifest = client.get(
        "/api/app/update-info", headers={"Authorization": f"Bearer {token}"}
    )
    assert manifest.status_code == 200
    data = manifest.json()
    assert data["version_code"] == 2
    assert data["version_name"] == "0.4.0"
    assert data["apk_url"] == "https://tv.example.com/api/app/download/alexa-tv-0.4.0.apk"
    assert data["sha256"] == expected_sha

    # Descarga autenticada válida
    dl = client.get(
        "/api/app/download/alexa-tv-0.4.0.apk",
        headers={"Authorization": f"Bearer {token}"},
    )
    assert dl.status_code == 200
    assert dl.content == apk_bytes

    # Bloqueo de path traversal / archivos no .apk
    bad = client.get(
        "/api/app/download/latest.json",
        headers={"Authorization": f"Bearer {token}"},
    )
    assert bad.status_code == 404
