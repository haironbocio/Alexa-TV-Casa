from __future__ import annotations

import logging
from fastapi import APIRouter, WebSocket, WebSocketDisconnect

from security.auth import extract_bearer_token, hash_token
from services.device_store import utc_now_iso

logger = logging.getLogger(__name__)
router = APIRouter(tags=["websocket"])


@router.websocket("/ws/device/{device_id}")
async def device_websocket(websocket: WebSocket, device_id: str) -> None:
    device_store = websocket.app.state.device_store
    connection_manager = websocket.app.state.connection_manager

    token = extract_bearer_token(websocket.headers.get("authorization"))
    if not token:
        await websocket.close(code=4401, reason="Missing Bearer token")
        return

    device = device_store.get_device_by_token_hash(hash_token(token))
    if device is None or device["device_id"] != device_id:
        await websocket.close(code=4401, reason="Invalid device credentials")
        return

    await connection_manager.connect(device_id, websocket)
    device_store.update_heartbeat(device_id=device_id)
    device_store.add_log(
        event_type="websocket",
        device_id=device_id,
        source="WebSocket",
        success=True,
        status="WS_CONNECTED",
        message=f"TV Box '{device['device_name']}' conectado por WebSocket.",
    )

    try:
        await websocket.send_json(
            {
                "type": "welcome",
                "device_id": device_id,
                "server_time": utc_now_iso(),
            }
        )

        while True:
            data = await websocket.receive_json()
            if not isinstance(data, dict):
                continue

            msg_type = str(data.get("type", "")).lower()
            if msg_type == "ack":
                connection_manager.resolve_ack(data)
            elif msg_type == "ping":
                device_store.update_heartbeat(device_id=device_id)
                await websocket.send_json(
                    {"type": "pong", "server_time": utc_now_iso()}
                )
            elif msg_type == "pong":
                device_store.update_heartbeat(device_id=device_id)
            elif msg_type == "heartbeat":
                device_store.update_heartbeat(
                    device_id=device_id,
                    local_ip=str(data.get("local_ip", "")),
                    android_version=str(data.get("android_version", "")),
                    sdk_int=int(data.get("sdk_int", 0) or 0),
                    app_version=str(data.get("app_version", "")),
                    permissions=data.get("permissions")
                    if isinstance(data.get("permissions"), dict)
                    else None,
                )
            else:
                logger.debug("Mensaje WebSocket ignorado (%s) de %s", msg_type, device_id)
    except WebSocketDisconnect:
        pass
    except Exception as exc:
        logger.warning("Error en WebSocket para %s: %s", device_id, exc)
    finally:
        await connection_manager.disconnect(device_id, websocket)
        device_store.add_log(
            event_type="websocket",
            device_id=device_id,
            source="WebSocket",
            success=False,
            status="WS_DISCONNECTED",
            message=f"TV Box '{device['device_name']}' desconectado.",
        )
