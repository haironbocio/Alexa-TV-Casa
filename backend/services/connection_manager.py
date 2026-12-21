from __future__ import annotations

import asyncio
import logging
import time
from typing import Any
from fastapi import WebSocket

logger = logging.getLogger(__name__)


class ConnectionManager:
    """
    Gestiona las conexiones WebSocket persistentes (WSS) de cada TV Box
    y correlaciona cada command_id enviado con su ACK real desde Android.
    """

    def __init__(self) -> None:
        self._connections: dict[str, WebSocket] = {}
        self._pending_acks: dict[str, asyncio.Future[dict[str, Any]]] = {}
        self._lock = asyncio.Lock()

    async def connect(self, device_id: str, websocket: WebSocket) -> None:
        await websocket.accept()
        previous: WebSocket | None = None
        async with self._lock:
            previous = self._connections.get(device_id)
            self._connections[device_id] = websocket

        if previous is not None and previous is not websocket:
            try:
                await previous.close(code=4000, reason="Replaced by newer connection")
            except Exception:
                pass
        logger.info("WebSocket conectado para dispositivo %s", device_id)

    async def disconnect(self, device_id: str, websocket: WebSocket) -> None:
        async with self._lock:
            current = self._connections.get(device_id)
            if current is websocket:
                self._connections.pop(device_id, None)
                logger.info("WebSocket desconectado para dispositivo %s", device_id)

    def is_connected(self, device_id: str) -> bool:
        return device_id in self._connections

    def connected_device_ids(self) -> list[str]:
        return list(self._connections.keys())

    async def send_command_and_wait(
        self,
        *,
        device_id: str,
        command_id: str,
        command: str,
        source: str,
        payload: dict[str, str],
        timeout_seconds: float,
    ) -> dict[str, Any]:
        websocket = self._connections.get(device_id)
        if websocket is None:
            return {
                "success": False,
                "status": "DEVICE_OFFLINE",
                "message": "El TV Box no está conectado al servidor en este momento.",
                "detail": f"No hay sesión WebSocket activa para {device_id}.",
                "latency_ms": None,
            }

        loop = asyncio.get_running_loop()
        future: asyncio.Future[dict[str, Any]] = loop.create_future()
        self._pending_acks[command_id] = future
        started = time.perf_counter()

        frame = {
            "type": "command",
            "command_id": command_id,
            "command": command,
            "source": source,
            "payload": payload,
        }

        try:
            await websocket.send_json(frame)
            ack = await asyncio.wait_for(future, timeout=timeout_seconds)
            latency_ms = int((time.perf_counter() - started) * 1000)
            ack_status = str(ack.get("status", "ERROR")).upper()
            success = bool(ack.get("success", ack_status == "OK"))
            return {
                "success": success,
                "status": ack_status,
                "message": str(ack.get("message", "Comando procesado")),
                "detail": str(ack.get("detail", "")),
                "latency_ms": latency_ms,
            }
        except asyncio.TimeoutError:
            return {
                "success": False,
                "status": "TIMEOUT",
                "message": "El TV Box no respondió a tiempo.",
                "detail": f"Sin confirmación tras {timeout_seconds:.1f}s.",
                "latency_ms": int((time.perf_counter() - started) * 1000),
            }
        except Exception as exc:
            await self.disconnect(device_id, websocket)
            return {
                "success": False,
                "status": "TRANSPORT_ERROR",
                "message": "Se interrumpió la conexión con el TV Box al enviar el comando.",
                "detail": str(exc),
                "latency_ms": int((time.perf_counter() - started) * 1000),
            }
        finally:
            self._pending_acks.pop(command_id, None)

    def resolve_ack(self, ack_payload: dict[str, Any]) -> bool:
        command_id = str(ack_payload.get("command_id", "")).strip()
        if not command_id:
            return False
        future = self._pending_acks.get(command_id)
        if future is not None and not future.done():
            future.set_result(ack_payload)
            return True
        return False
