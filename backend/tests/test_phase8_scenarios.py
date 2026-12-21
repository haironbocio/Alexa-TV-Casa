from __future__ import annotations

import threading
import time
from pathlib import Path

from fastapi.testclient import TestClient

from config import Settings
from main import create_app
from schemas import TvCommand

ADMIN_KEY = "phase8-admin-key-0123456789abcdef0123"
PAIRING_KEY = "phase8-pairing-key-fedcba9876543210ff"


def test_all_18_commands_roundtrip_and_logs(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "phase8_all18.db"),
        command_timeout_seconds=3.0,
        rate_limit_per_minute=200,
    )
    app = create_app(custom_settings=settings)

    with TestClient(app) as client:
        reg = client.post(
            "/api/register",
            headers={"X-Pairing-Key": PAIRING_KEY},
            json={"device_id": "tvr3-phase8", "device_name": "TVR3 Box S", "sdk_int": 33},
        ).json()
        token = reg["device_token"]

        assert len(list(TvCommand)) == 18

        with client.websocket_connect(
            "/ws/device/tvr3-phase8",
            headers={"Authorization": f"Bearer {token}"},
        ) as ws:
            assert ws.receive_json()["type"] == "welcome"

            for cmd in TvCommand:
                holder: dict = {}

                def send_one(c=cmd.value):
                    r = client.post(
                        "/api/command",
                        headers={"Authorization": f"Bearer {ADMIN_KEY}"},
                        json={"command": c, "source": "Phase8Test"},
                    )
                    holder["status_code"] = r.status_code
                    holder["json"] = r.json()

                t = threading.Thread(target=send_one)
                t.start()
                frame = ws.receive_json()
                assert frame["command"] == cmd.value
                ws.send_json(
                    {
                        "type": "ack",
                        "command_id": frame["command_id"],
                        "command": cmd.value,
                        "status": "OK",
                        "success": True,
                        "message": f"Ejecutado {cmd.value}",
                    }
                )
                t.join(timeout=3.0)
                assert holder["status_code"] == 200
                assert holder["json"]["success"] is True

        logs = client.get(
            "/api/logs?limit=50",
            headers={"Authorization": f"Bearer {ADMIN_KEY}"},
        ).json()
        assert logs["count"] >= 18
        # Garantiza que el token jamás aparece en los logs
        serialized_logs = str(logs)
        assert token not in serialized_logs
        assert PAIRING_KEY not in serialized_logs


def test_command_timeout_and_wifi_drop_recovery(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "phase8_recovery.db"),
        command_timeout_seconds=1.0,
        rate_limit_per_minute=200,
    )
    app = create_app(custom_settings=settings)

    with TestClient(app) as client:
        reg = client.post(
            "/api/register",
            headers={"X-Pairing-Key": PAIRING_KEY},
            json={"device_id": "tvr3-wifi", "device_name": "TVR3 Box S", "sdk_int": 33},
        ).json()
        token = reg["device_token"]

        # 1. Simular dispositivo colgado que no envía ACK -> TIMEOUT honesto
        with client.websocket_connect(
            "/ws/device/tvr3-wifi",
            headers={"Authorization": f"Bearer {token}"},
        ) as ws:
            assert ws.receive_json()["type"] == "welcome"
            holder: dict = {}

            def send_no_ack():
                r = client.post(
                    "/api/command",
                    headers={"Authorization": f"Bearer {ADMIN_KEY}"},
                    json={"command": "VOLUME_UP"},
                )
                holder["json"] = r.json()

            t = threading.Thread(target=send_no_ack)
            t.start()
            _ = ws.receive_json()  # recibido pero sin responder ACK
            t.join(timeout=3.0)
            assert holder["json"]["success"] is False
            assert holder["json"]["status"] == "TIMEOUT"

        # 2. Corte de Wi-Fi: dispositivo desconectado -> DEVICE_OFFLINE
        time.sleep(0.05)
        offline = client.post(
            "/api/command",
            headers={"Authorization": f"Bearer {ADMIN_KEY}"},
            json={"command": "OPEN_YOUTUBE"},
        ).json()
        assert offline["status"] == "DEVICE_OFFLINE"

        # 3. Reconexión Wi-Fi: vuelve a conectar con el mismo token y ejecuta correctamente
        with client.websocket_connect(
            "/ws/device/tvr3-wifi",
            headers={"Authorization": f"Bearer {token}"},
        ) as ws2:
            assert ws2.receive_json()["type"] == "welcome"
            holder2: dict = {}

            def send_after_reconnect():
                r = client.post(
                    "/api/command",
                    headers={"Authorization": f"Bearer {ADMIN_KEY}"},
                    json={"command": "OPEN_YOUTUBE"},
                )
                holder2["json"] = r.json()

            t2 = threading.Thread(target=send_after_reconnect)
            t2.start()
            frame = ws2.receive_json()
            ws2.send_json(
                {
                    "type": "ack",
                    "command_id": frame["command_id"],
                    "command": "OPEN_YOUTUBE",
                    "status": "OK",
                    "success": True,
                    "message": "Abriendo YouTube",
                }
            )
            t2.join(timeout=3.0)
            assert holder2["json"]["success"] is True
            assert holder2["json"]["status"] == "OK"


def test_rate_limiting_protects_api(tmp_path: Path):
    settings = Settings(
        app_env="development",
        admin_api_key=ADMIN_KEY,
        pairing_secret=PAIRING_KEY,
        database_path=str(tmp_path / "phase8_rl.db"),
        rate_limit_per_minute=5,
    )
    app = create_app(custom_settings=settings)

    with TestClient(app) as client:
        codes = [
            client.get("/api/status", headers={"Authorization": f"Bearer {ADMIN_KEY}"}).status_code
            for _ in range(7)
        ]
        assert codes[:5] == [200, 200, 200, 200, 200]
        assert 429 in codes[5:]
