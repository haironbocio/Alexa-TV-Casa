from __future__ import annotations

import hashlib
import hmac
import secrets
import time
from collections import defaultdict, deque
from dataclasses import dataclass
from fastapi import Depends, Header, HTTPException, Request, status

from config import Settings, get_settings


def generate_device_token() -> str:
    """Genera un token aleatorio de alta entropía (256 bits URL-safe)."""
    return secrets.token_urlsafe(32)


def hash_token(token: str) -> str:
    """Almacena únicamente el hash SHA-256 del token en base de datos."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def constant_time_equals(a: str, b: str) -> bool:
    if not a or not b:
        return False
    return hmac.compare_digest(a.encode("utf-8"), b.encode("utf-8"))


def extract_bearer_token(authorization: str | None) -> str | None:
    if not authorization:
        return None
    parts = authorization.strip().split(" ", 1)
    if len(parts) == 2 and parts[0].lower() == "bearer" and parts[1].strip():
        return parts[1].strip()
    return None


@dataclass(frozen=True)
class AuthContext:
    role: str  # "admin" | "device"
    device_id: str | None = None


class InMemoryRateLimiter:
    """Rate limiter por ventana deslizante de 60 s en memoria."""

    def __init__(self, max_requests_per_minute: int = 60) -> None:
        self.max_requests = max_requests_per_minute
        self._buckets: dict[str, deque[float]] = defaultdict(deque)

    def check(self, client_key: str) -> None:
        now = time.monotonic()
        window_start = now - 60.0
        bucket = self._buckets[client_key]
        while bucket and bucket[0] < window_start:
            bucket.popleft()
        if len(bucket) >= self.max_requests:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Demasiadas solicitudes. Intenta nuevamente en unos segundos.",
            )
        bucket.append(now)


def require_pairing_secret(
    x_pairing_key: str | None = Header(default=None, alias="X-Pairing-Key"),
    settings: Settings = Depends(get_settings),
) -> None:
    expected = settings.pairing_secret.strip()
    if not expected:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="PAIRING_SECRET no está configurado en el servidor.",
        )
    if not x_pairing_key or not constant_time_equals(x_pairing_key.strip(), expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Clave de emparejamiento inválida.",
        )


def require_admin_auth(
    authorization: str | None = Header(default=None),
    x_api_key: str | None = Header(default=None, alias="X-API-Key"),
    settings: Settings = Depends(get_settings),
) -> AuthContext:
    expected = settings.admin_api_key.strip()
    if not expected:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="ADMIN_API_KEY no está configurado en el servidor.",
        )
    candidate = x_api_key.strip() if x_api_key else extract_bearer_token(authorization)
    if not candidate or not constant_time_equals(candidate, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Token administrativo inválido o ausente.",
        )
    return AuthContext(role="admin")


def require_device_or_admin_auth(
    request: Request,
    authorization: str | None = Header(default=None),
    x_api_key: str | None = Header(default=None, alias="X-API-Key"),
    settings: Settings = Depends(get_settings),
) -> AuthContext:
    admin_key = settings.admin_api_key.strip()
    candidate = x_api_key.strip() if x_api_key else extract_bearer_token(authorization)
    if not candidate:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Se requiere autenticación Bearer o X-API-Key.",
        )

    if admin_key and constant_time_equals(candidate, admin_key):
        return AuthContext(role="admin")

    device_store = request.app.state.device_store
    device = device_store.get_device_by_token_hash(hash_token(candidate))
    if device is not None:
        return AuthContext(role="device", device_id=device["device_id"])

    raise HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="Credenciales inválidas.",
    )


def require_device_auth(
    request: Request,
    authorization: str | None = Header(default=None),
) -> AuthContext:
    token = extract_bearer_token(authorization)
    if not token:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Se requiere Authorization: Bearer <device_token>.",
        )
    device_store = request.app.state.device_store
    device = device_store.get_device_by_token_hash(hash_token(token))
    if device is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Token de dispositivo inválido.",
        )
    return AuthContext(role="device", device_id=device["device_id"])
