from __future__ import annotations

import uuid

from config import Settings
from schemas import CommandResponse, TvCommand
from services.connection_manager import ConnectionManager
from services.device_store import DeviceStore
from services.youtube_resolver import resolve_youtube_video_id


class CommandService:
    """Orquesta la resolución del dispositivo objetivo, envío por WSS y registro en SQLite."""

    def __init__(
        self,
        *,
        device_store: DeviceStore,
        connection_manager: ConnectionManager,
        settings: Settings,
    ) -> None:
        self.device_store = device_store
        self.connection_manager = connection_manager
        self.settings = settings

    def resolve_target_device_id(self, requested_device_id: str | None) -> str | None:
        if requested_device_id:
            return requested_device_id

        connected = self.connection_manager.connected_device_ids()
        if connected:
            return connected[0]

        registered = self.device_store.list_devices()
        if registered:
            return registered[0]["device_id"]
        return None

    async def execute_command(
        self,
        *,
        command: TvCommand,
        device_id: str | None = None,
        source: str = "API",
        payload: dict[str, str] | None = None,
    ) -> CommandResponse:
        command_id = str(uuid.uuid4())
        target_id = self.resolve_target_device_id(device_id)

        if target_id is None:
            message = "No hay ningún TV Box registrado todavía."
            self.device_store.add_log(
                event_type="command",
                device_id=None,
                command=command.value,
                source=source,
                success=False,
                status="NO_DEVICE_REGISTERED",
                message=message,
                detail="Registra el TV Box mediante POST /api/register antes de enviar comandos.",
            )
            return CommandResponse(
                command_id=command_id,
                device_id="",
                command=command,
                success=False,
                status="NO_DEVICE_REGISTERED",
                message=message,
                detail="Registra el TV Box en la aplicación Android.",
            )

        if self.device_store.get_device(target_id) is None:
            message = f"El dispositivo '{target_id}' no está registrado."
            self.device_store.add_log(
                event_type="command",
                device_id=target_id,
                command=command.value,
                source=source,
                success=False,
                status="DEVICE_NOT_FOUND",
                message=message,
            )
            return CommandResponse(
                command_id=command_id,
                device_id=target_id,
                command=command,
                success=False,
                status="DEVICE_NOT_FOUND",
                message=message,
            )

        enriched_payload = dict(payload or {})
        if (
            command == TvCommand.SEARCH_AND_PLAY
            and enriched_payload.get("query")
            and not enriched_payload.get("video_id")
            and enriched_payload.get("app", "").strip().lower() in {"", "youtube", "you tube", "yt"}
            and self.settings.app_env.lower() != "test"
        ):
            resolved_id = await resolve_youtube_video_id(enriched_payload["query"], timeout_seconds=2.5)
            if resolved_id:
                enriched_payload["video_id"] = resolved_id

        outcome = await self.connection_manager.send_command_and_wait(
            device_id=target_id,
            command_id=command_id,
            command=command.value,
            source=source,
            payload=enriched_payload,
            timeout_seconds=self.settings.command_timeout_seconds,
        )

        self.device_store.add_log(
            event_type="command",
            device_id=target_id,
            command=command.value,
            source=source,
            success=outcome["success"],
            status=outcome["status"],
            message=outcome["message"],
            detail=outcome["detail"],
        )

        return CommandResponse(
            command_id=command_id,
            device_id=target_id,
            command=command,
            success=outcome["success"],
            status=outcome["status"],
            message=outcome["message"],
            detail=outcome["detail"],
            latency_ms=outcome["latency_ms"],
        )
