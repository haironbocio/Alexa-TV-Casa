from __future__ import annotations

from enum import Enum
from typing import Any
from pydantic import BaseModel, Field, field_validator


class TvCommand(str, Enum):
    OPEN_YOUTUBE = "OPEN_YOUTUBE"
    OPEN_NETFLIX = "OPEN_NETFLIX"
    OPEN_DISNEY = "OPEN_DISNEY"
    OPEN_PRIME_VIDEO = "OPEN_PRIME_VIDEO"
    OPEN_SPOTIFY = "OPEN_SPOTIFY"
    GO_HOME = "GO_HOME"
    GO_BACK = "GO_BACK"
    OPEN_SETTINGS = "OPEN_SETTINGS"
    VOLUME_UP = "VOLUME_UP"
    VOLUME_DOWN = "VOLUME_DOWN"
    MUTE = "MUTE"
    PLAY_PAUSE = "PLAY_PAUSE"
    NAVIGATE_UP = "NAVIGATE_UP"
    NAVIGATE_DOWN = "NAVIGATE_DOWN"
    NAVIGATE_LEFT = "NAVIGATE_LEFT"
    NAVIGATE_RIGHT = "NAVIGATE_RIGHT"
    SELECT = "SELECT"
    POWER_OFF = "POWER_OFF"
    OPEN_APP = "OPEN_APP"
    CLOSE_CURRENT_APP = "CLOSE_CURRENT_APP"
    CLOSE_APP = "CLOSE_APP"
    CLOSE_ALL_APPS = "CLOSE_ALL_APPS"
    SEARCH_AND_PLAY = "SEARCH_AND_PLAY"
    SEARCH_CONTENT = "SEARCH_CONTENT"
    SET_VOLUME = "SET_VOLUME"
    FAST_FORWARD = "FAST_FORWARD"
    REWIND = "REWIND"


class DeviceRegisterRequest(BaseModel):
    device_id: str = Field(min_length=4, max_length=64, pattern=r"^[a-zA-Z0-9._-]+$")
    device_name: str = Field(default="TVR3 Box S", min_length=1, max_length=80)
    android_version: str = Field(default="unknown", max_length=32)
    sdk_int: int = Field(default=0, ge=0, le=99)
    local_ip: str = Field(default="", max_length=64)
    app_version: str = Field(default="0.3.0", max_length=32)


class DeviceRegisterResponse(BaseModel):
    device_id: str
    device_name: str
    device_token: str
    registered_at: str
    ws_path: str


class HeartbeatRequest(BaseModel):
    device_id: str = Field(min_length=4, max_length=64, pattern=r"^[a-zA-Z0-9._-]+$")
    local_ip: str = Field(default="", max_length=64)
    android_version: str = Field(default="", max_length=32)
    sdk_int: int = Field(default=0, ge=0, le=99)
    app_version: str = Field(default="", max_length=32)
    permissions: dict[str, bool] = Field(default_factory=dict)


class HeartbeatResponse(BaseModel):
    status: str = "ok"
    device_id: str
    server_time: str
    ws_connected: bool


class CommandRequest(BaseModel):
    command: TvCommand
    device_id: str | None = Field(default=None, min_length=4, max_length=64, pattern=r"^[a-zA-Z0-9._-]+$")
    source: str = Field(default="API", min_length=1, max_length=40)
    payload: dict[str, str] = Field(default_factory=dict)

    @field_validator("payload")
    @classmethod
    def limit_payload_size(cls, value: dict[str, str]) -> dict[str, str]:
        if len(value) > 10:
            raise ValueError("El payload no puede tener más de 10 campos.")
        return value


class CommandResponse(BaseModel):
    command_id: str
    device_id: str
    command: TvCommand
    success: bool
    status: str
    message: str
    detail: str = ""
    latency_ms: int | None = None


class DeviceStatusInfo(BaseModel):
    device_id: str
    device_name: str
    connected: bool
    local_ip: str
    android_version: str
    sdk_int: int
    app_version: str
    last_heartbeat: str | None
    registered_at: str
    permissions: dict[str, bool] = Field(default_factory=dict)


class SystemStatusResponse(BaseModel):
    status: str = "online"
    server_time: str
    alexa_configured: bool
    connected_devices_count: int
    registered_devices_count: int
    devices: list[DeviceStatusInfo]


class EventLogItem(BaseModel):
    id: int
    timestamp: str
    device_id: str | None
    event_type: str
    command: str | None
    source: str
    success: bool
    status: str
    message: str
    detail: str


class LogsResponse(BaseModel):
    count: int
    logs: list[EventLogItem]


class AppUpdateManifestResponse(BaseModel):
    version_code: int
    version_name: str
    apk_url: str
    sha256: str
    changelog: str
    mandatory: bool = False
    published_at: str | None = None
    extra: dict[str, Any] = Field(default_factory=dict)
