from __future__ import annotations

import json
import sqlite3
import threading
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


class DeviceStore:
    """Almacenamiento SQLite thread-safe para dispositivos registrados y logs de eventos."""

    MAX_STORED_LOGS = 1000

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._init_db()

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        conn.row_factory = sqlite3.Row
        return conn

    def _init_db(self) -> None:
        with self._lock, self._connect() as conn:
            conn.execute("PRAGMA journal_mode=WAL;")
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS devices (
                    device_id TEXT PRIMARY KEY,
                    device_name TEXT NOT NULL,
                    token_hash TEXT NOT NULL UNIQUE,
                    local_ip TEXT NOT NULL DEFAULT '',
                    android_version TEXT NOT NULL DEFAULT '',
                    sdk_int INTEGER NOT NULL DEFAULT 0,
                    app_version TEXT NOT NULL DEFAULT '',
                    permissions_json TEXT NOT NULL DEFAULT '{}',
                    registered_at TEXT NOT NULL,
                    last_heartbeat TEXT
                );
                """
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS event_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    timestamp TEXT NOT NULL,
                    device_id TEXT,
                    event_type TEXT NOT NULL,
                    command TEXT,
                    source TEXT NOT NULL,
                    success INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    message TEXT NOT NULL,
                    detail TEXT NOT NULL DEFAULT ''
                );
                """
            )
            conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_event_logs_ts ON event_logs(id DESC);"
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS oauth_codes (
                    code_hash TEXT PRIMARY KEY,
                    client_id TEXT NOT NULL,
                    redirect_uri TEXT NOT NULL,
                    scope TEXT NOT NULL DEFAULT '',
                    expires_at TEXT NOT NULL,
                    used INTEGER NOT NULL DEFAULT 0
                );
                """
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS oauth_tokens (
                    access_token_hash TEXT PRIMARY KEY,
                    refresh_token_hash TEXT NOT NULL UNIQUE,
                    client_id TEXT NOT NULL,
                    scope TEXT NOT NULL DEFAULT '',
                    expires_at TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );
                """
            )

    def upsert_device(
        self,
        device_id: str,
        device_name: str,
        token_hash: str,
        local_ip: str = "",
        android_version: str = "",
        sdk_int: int = 0,
        app_version: str = "",
    ) -> dict[str, Any]:
        now = utc_now_iso()
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                INSERT INTO devices (
                    device_id, device_name, token_hash, local_ip,
                    android_version, sdk_int, app_version, registered_at, last_heartbeat
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(device_id) DO UPDATE SET
                    device_name = excluded.device_name,
                    token_hash = excluded.token_hash,
                    local_ip = excluded.local_ip,
                    android_version = excluded.android_version,
                    sdk_int = excluded.sdk_int,
                    app_version = excluded.app_version,
                    registered_at = excluded.registered_at,
                    last_heartbeat = excluded.last_heartbeat;
                """,
                (
                    device_id,
                    device_name,
                    token_hash,
                    local_ip,
                    android_version,
                    sdk_int,
                    app_version,
                    now,
                    now,
                ),
            )
        return self.get_device(device_id) or {}

    def get_device(self, device_id: str) -> dict[str, Any] | None:
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM devices WHERE device_id = ?;", (device_id,)
            ).fetchone()
        return self._row_to_device(row) if row else None

    def get_device_by_token_hash(self, token_hash: str) -> dict[str, Any] | None:
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM devices WHERE token_hash = ?;", (token_hash,)
            ).fetchone()
        return self._row_to_device(row) if row else None

    def list_devices(self) -> list[dict[str, Any]]:
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                "SELECT * FROM devices ORDER BY registered_at DESC;"
            ).fetchall()
        return [self._row_to_device(r) for r in rows]

    def update_heartbeat(
        self,
        device_id: str,
        local_ip: str = "",
        android_version: str = "",
        sdk_int: int = 0,
        app_version: str = "",
        permissions: dict[str, bool] | None = None,
    ) -> str:
        now = utc_now_iso()
        with self._lock, self._connect() as conn:
            current = conn.execute(
                "SELECT * FROM devices WHERE device_id = ?;", (device_id,)
            ).fetchone()
            if current is None:
                return now

            merged_ip = local_ip or current["local_ip"]
            merged_android = android_version or current["android_version"]
            merged_sdk = sdk_int if sdk_int > 0 else current["sdk_int"]
            merged_app = app_version or current["app_version"]
            merged_perms = (
                json.dumps(permissions, ensure_ascii=False)
                if permissions
                else current["permissions_json"]
            )
            conn.execute(
                """
                UPDATE devices
                SET local_ip = ?,
                    android_version = ?,
                    sdk_int = ?,
                    app_version = ?,
                    permissions_json = ?,
                    last_heartbeat = ?
                WHERE device_id = ?;
                """,
                (
                    merged_ip,
                    merged_android,
                    merged_sdk,
                    merged_app,
                    merged_perms,
                    now,
                    device_id,
                ),
            )
        return now

    def add_log(
        self,
        *,
        event_type: str,
        source: str,
        success: bool,
        status: str,
        message: str,
        detail: str = "",
        device_id: str | None = None,
        command: str | None = None,
    ) -> int:
        now = utc_now_iso()
        with self._lock, self._connect() as conn:
            cursor = conn.execute(
                """
                INSERT INTO event_logs (
                    timestamp, device_id, event_type, command,
                    source, success, status, message, detail
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);
                """,
                (
                    now,
                    device_id,
                    event_type,
                    command,
                    source,
                    1 if success else 0,
                    status,
                    message,
                    detail,
                ),
            )
            log_id = int(cursor.lastrowid or 0)
            conn.execute(
                """
                DELETE FROM event_logs
                WHERE id NOT IN (
                    SELECT id FROM event_logs ORDER BY id DESC LIMIT ?
                );
                """,
                (self.MAX_STORED_LOGS,),
            )
        return log_id

    def get_logs(
        self, limit: int = 50, device_id: str | None = None
    ) -> list[dict[str, Any]]:
        clamped = max(1, min(limit, 200))
        with self._lock, self._connect() as conn:
            if device_id:
                rows = conn.execute(
                    """
                    SELECT * FROM event_logs
                    WHERE device_id = ?
                    ORDER BY id DESC
                    LIMIT ?;
                    """,
                    (device_id, clamped),
                ).fetchall()
            else:
                rows = conn.execute(
                    """
                    SELECT * FROM event_logs
                    ORDER BY id DESC
                    LIMIT ?;
                    """,
                    (clamped,),
                ).fetchall()
        return [
            {
                "id": r["id"],
                "timestamp": r["timestamp"],
                "device_id": r["device_id"],
                "event_type": r["event_type"],
                "command": r["command"],
                "source": r["source"],
                "success": bool(r["success"]),
                "status": r["status"],
                "message": r["message"],
                "detail": r["detail"],
            }
            for r in rows
        ]

    def store_oauth_code(
        self,
        *,
        code_hash: str,
        client_id: str,
        redirect_uri: str,
        scope: str = "",
        ttl_seconds: int = 300,
    ) -> None:
        expires = (datetime.now(timezone.utc) + timedelta(seconds=ttl_seconds)).isoformat()
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                INSERT INTO oauth_codes (code_hash, client_id, redirect_uri, scope, expires_at, used)
                VALUES (?, ?, ?, ?, ?, 0);
                """,
                (code_hash, client_id, redirect_uri, scope, expires),
            )

    def consume_oauth_code(
        self,
        *,
        code_hash: str,
        client_id: str,
        redirect_uri: str,
    ) -> dict[str, Any] | None:
        now = datetime.now(timezone.utc)
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM oauth_codes WHERE code_hash = ?;",
                (code_hash,),
            ).fetchone()
            if row is None or int(row["used"]) != 0:
                return None
            if row["client_id"] != client_id or row["redirect_uri"] != redirect_uri:
                return None
            expires_at = datetime.fromisoformat(row["expires_at"])
            if expires_at < now:
                conn.execute("DELETE FROM oauth_codes WHERE code_hash = ?;", (code_hash,))
                return None
            conn.execute("UPDATE oauth_codes SET used = 1 WHERE code_hash = ?;", (code_hash,))
            return {
                "client_id": row["client_id"],
                "scope": row["scope"],
            }

    def store_oauth_tokens(
        self,
        *,
        access_token_hash: str,
        refresh_token_hash: str,
        client_id: str,
        scope: str = "",
        ttl_seconds: int = 3600,
    ) -> None:
        now = datetime.now(timezone.utc)
        expires = (now + timedelta(seconds=ttl_seconds)).isoformat()
        with self._lock, self._connect() as conn:
            conn.execute(
                """
                INSERT INTO oauth_tokens (
                    access_token_hash, refresh_token_hash, client_id, scope, expires_at, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?);
                """,
                (access_token_hash, refresh_token_hash, client_id, scope, expires, now.isoformat()),
            )

    def validate_oauth_access_token(self, access_token_hash: str) -> str:
        """
        Devuelve: 'VALID', 'EXPIRED' o 'INVALID'.
        """
        now = datetime.now(timezone.utc)
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT expires_at FROM oauth_tokens WHERE access_token_hash = ?;",
                (access_token_hash,),
            ).fetchone()
            if row is None:
                return "INVALID"
            expires_at = datetime.fromisoformat(row["expires_at"])
            if expires_at < now:
                return "EXPIRED"
            return "VALID"

    def rotate_oauth_refresh_token(
        self,
        *,
        old_refresh_hash: str,
        client_id: str,
        new_access_hash: str,
        new_refresh_hash: str,
        ttl_seconds: int = 3600,
    ) -> dict[str, Any] | None:
        now = datetime.now(timezone.utc)
        expires = (now + timedelta(seconds=ttl_seconds)).isoformat()
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM oauth_tokens WHERE refresh_token_hash = ?;",
                (old_refresh_hash,),
            ).fetchone()
            if row is None or row["client_id"] != client_id:
                return None
            scope = row["scope"]
            conn.execute(
                "DELETE FROM oauth_tokens WHERE refresh_token_hash = ?;",
                (old_refresh_hash,),
            )
            conn.execute(
                """
                INSERT INTO oauth_tokens (
                    access_token_hash, refresh_token_hash, client_id, scope, expires_at, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?);
                """,
                (new_access_hash, new_refresh_hash, client_id, scope, expires, now.isoformat()),
            )
            return {"client_id": client_id, "scope": scope}

    @staticmethod
    def _row_to_device(row: sqlite3.Row) -> dict[str, Any]:
        try:
            perms = json.loads(row["permissions_json"] or "{}")
            if not isinstance(perms, dict):
                perms = {}
        except json.JSONDecodeError:
            perms = {}
        return {
            "device_id": row["device_id"],
            "device_name": row["device_name"],
            "local_ip": row["local_ip"],
            "android_version": row["android_version"],
            "sdk_int": row["sdk_int"],
            "app_version": row["app_version"],
            "permissions": perms,
            "registered_at": row["registered_at"],
            "last_heartbeat": row["last_heartbeat"],
        }
