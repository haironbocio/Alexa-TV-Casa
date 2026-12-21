from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from fastapi.responses import FileResponse

from config import Settings
from schemas import (
    AppUpdateManifestResponse,
    CommandRequest,
    CommandResponse,
    DeviceRegisterRequest,
    DeviceRegisterResponse,
    DeviceStatusInfo,
    EventLogItem,
    HeartbeatRequest,
    HeartbeatResponse,
    LogsResponse,
    SystemStatusResponse,
)
from security.auth import (
    AuthContext,
    generate_device_token,
    hash_token,
    require_admin_auth,
    require_device_auth,
    require_device_or_admin_auth,
    require_pairing_secret,
)
from services.device_store import utc_now_iso

router = APIRouter(prefix="/api", tags=["controller"])


@router.post("/register", response_model=DeviceRegisterResponse, status_code=status.HTTP_201_CREATED)
async def register_device(
    body: DeviceRegisterRequest,
    request: Request,
    _: None = Depends(require_pairing_secret),
) -> DeviceRegisterResponse:
    device_store = request.app.state.device_store
    raw_token = generate_device_token()
    record = device_store.upsert_device(
        device_id=body.device_id,
        device_name=body.device_name,
        token_hash=hash_token(raw_token),
        local_ip=body.local_ip,
        android_version=body.android_version,
        sdk_int=body.sdk_int,
        app_version=body.app_version,
    )
    device_store.add_log(
        event_type="register",
        device_id=body.device_id,
        source="Device",
        success=True,
        status="REGISTERED",
        message=f"Dispositivo '{body.device_name}' registrado correctamente.",
        detail=f"Android {body.android_version} (API {body.sdk_int}) · App {body.app_version}",
    )
    return DeviceRegisterResponse(
        device_id=record["device_id"],
        device_name=record["device_name"],
        device_token=raw_token,
        registered_at=record["registered_at"],
        ws_path=f"/ws/device/{record['device_id']}",
    )


@router.post("/heartbeat", response_model=HeartbeatResponse)
async def device_heartbeat(
    body: HeartbeatRequest,
    request: Request,
    auth: AuthContext = Depends(require_device_auth),
) -> HeartbeatResponse:
    if auth.device_id != body.device_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="El token no corresponde al device_id enviado.",
        )

    device_store = request.app.state.device_store
    connection_manager = request.app.state.connection_manager
    now = device_store.update_heartbeat(
        device_id=body.device_id,
        local_ip=body.local_ip,
        android_version=body.android_version,
        sdk_int=body.sdk_int,
        app_version=body.app_version,
        permissions=body.permissions,
    )
    return HeartbeatResponse(
        status="ok",
        device_id=body.device_id,
        server_time=now,
        ws_connected=connection_manager.is_connected(body.device_id),
    )


@router.post("/command", response_model=CommandResponse)
async def dispatch_command(
    body: CommandRequest,
    request: Request,
    _: AuthContext = Depends(require_admin_auth),
) -> CommandResponse:
    command_service = request.app.state.command_service
    return await command_service.execute_command(
        command=body.command,
        device_id=body.device_id,
        source=body.source,
        payload=body.payload,
    )


@router.get("/status", response_model=SystemStatusResponse)
async def get_status(
    request: Request,
    auth: AuthContext = Depends(require_device_or_admin_auth),
) -> SystemStatusResponse:
    settings: Settings = request.app.state.settings
    device_store = request.app.state.device_store
    connection_manager = request.app.state.connection_manager

    all_devices = device_store.list_devices()
    if auth.role == "device":
        visible = [d for d in all_devices if d["device_id"] == auth.device_id]
    else:
        visible = all_devices

    items = [
        DeviceStatusInfo(
            device_id=d["device_id"],
            device_name=d["device_name"],
            connected=connection_manager.is_connected(d["device_id"]),
            local_ip=d["local_ip"],
            android_version=d["android_version"],
            sdk_int=d["sdk_int"],
            app_version=d["app_version"],
            last_heartbeat=d["last_heartbeat"],
            registered_at=d["registered_at"],
            permissions=d["permissions"],
        )
        for d in visible
    ]

    connected_count = sum(1 for item in items if item.connected)
    return SystemStatusResponse(
        status="online",
        server_time=utc_now_iso(),
        alexa_configured=settings.alexa_configured,
        connected_devices_count=connected_count,
        registered_devices_count=len(items),
        devices=items,
    )


@router.get("/logs", response_model=LogsResponse)
async def get_logs(
    request: Request,
    limit: int = Query(default=50, ge=1, le=200),
    device_id: str | None = Query(default=None),
    auth: AuthContext = Depends(require_device_or_admin_auth),
) -> LogsResponse:
    device_store = request.app.state.device_store
    scoped_device_id = auth.device_id if auth.role == "device" else device_id
    rows = device_store.get_logs(limit=limit, device_id=scoped_device_id)
    return LogsResponse(
        count=len(rows),
        logs=[EventLogItem(**row) for row in rows],
    )


@router.get("/app/update-info", response_model=AppUpdateManifestResponse)
async def get_app_update_info(
    request: Request,
    _: AuthContext = Depends(require_device_or_admin_auth),
) -> AppUpdateManifestResponse:
    update_service = request.app.state.update_service
    return update_service.get_update_manifest()


@router.get("/app/download/{filename}")
async def download_release_apk(
    filename: str,
    request: Request,
    _: AuthContext = Depends(require_device_or_admin_auth),
) -> FileResponse:
    update_service = request.app.state.update_service
    apk_path = update_service.resolve_release_apk(filename)
    if apk_path is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Archivo APK no encontrado.",
        )
    return FileResponse(
        path=apk_path,
        media_type="application/vnd.android.package-archive",
        filename=apk_path.name,
    )
