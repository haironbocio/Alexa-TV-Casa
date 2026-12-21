from __future__ import annotations

import base64
import html
import secrets
from urllib.parse import urlencode, urlparse

from fastapi import APIRouter, Form, HTTPException, Query, Request, status
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse

from config import Settings
from security.auth import constant_time_equals, hash_token

router = APIRouter(prefix="/oauth", tags=["oauth"])

ALLOWED_ALEXA_REDIRECT_HOSTS = {
    "pitangui.amazon.com",
    "layla.amazon.com",
    "alexa.amazon.co.jp",
}


def is_allowed_redirect_uri(redirect_uri: str, settings: Settings) -> bool:
    parsed = urlparse(redirect_uri.strip())
    if parsed.scheme == "https" and (parsed.hostname or "").lower() in ALLOWED_ALEXA_REDIRECT_HOSTS:
        return parsed.path.startswith("/api/skill/link/")
    if settings.app_env.lower() == "development" and parsed.hostname in {"localhost", "127.0.0.1"}:
        return True
    return False


def _extract_client_credentials(
    request: Request,
    form_client_id: str | None,
    form_client_secret: str | None,
) -> tuple[str, str]:
    auth_header = request.headers.get("authorization", "")
    if auth_header.lower().startswith("basic "):
        try:
            decoded = base64.b64decode(auth_header[6:].strip()).decode("utf-8")
            cid, csec = decoded.split(":", 1)
            return cid.strip(), csec.strip()
        except Exception:
            return "", ""
    return (form_client_id or "").strip(), (form_client_secret or "").strip()


def _render_authorize_html(
    *,
    client_id: str,
    redirect_uri: str,
    state: str,
    scope: str,
    error_message: str = "",
) -> str:
    err_html = (
        f'<div class="error">{html.escape(error_message)}</div>' if error_message else ""
    )
    return f"""<!DOCTYPE html>
<html lang="es">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Vincular Alexa con Alexa TV Controller</title>
  <style>
    body {{ font-family: system-ui, -apple-system, sans-serif; background: #0d1117; color: #e6edf3;
           display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; padding: 16px; }}
    .card {{ background: #161b22; border: 1px solid #30363d; border-radius: 14px; padding: 24px;
             width: 100%; max-width: 400px; box-shadow: 0 12px 30px rgba(0,0,0,0.4); }}
    h1 {{ font-size: 20px; margin: 0 0 8px; color: #58a6ff; }}
    p {{ font-size: 14px; color: #8b949e; line-height: 1.45; }}
    label {{ display: block; font-size: 13px; margin: 16px 0 6px; color: #c9d1d9; }}
    input[type=password] {{ width: 100%; box-sizing: border-box; padding: 12px; border-radius: 8px;
                            border: 1px solid #30363d; background: #0d1117; color: #fff; font-size: 15px; }}
    button {{ width: 100%; margin-top: 18px; padding: 12px; border: 0; border-radius: 8px;
              background: #238636; color: #fff; font-size: 15px; font-weight: 600; cursor: pointer; }}
    button:hover {{ background: #2ea043; }}
    .error {{ background: rgba(248,81,73,0.15); border: 1px solid #f85149; color: #ffa198;
              padding: 10px 12px; border-radius: 8px; font-size: 13px; margin-bottom: 12px; }}
  </style>
</head>
<body>
  <div class="card">
    <h1>Alexa TV Controller</h1>
    <p>Autoriza a Amazon Alexa para controlar tu TV Box Android directamente por voz sin rutinas.</p>
    {err_html}
    <form method="post" action="/oauth/authorize">
      <input type="hidden" name="client_id" value="{html.escape(client_id)}" />
      <input type="hidden" name="redirect_uri" value="{html.escape(redirect_uri)}" />
      <input type="hidden" name="state" value="{html.escape(state)}" />
      <input type="hidden" name="scope" value="{html.escape(scope)}" />
      <label for="password">Clave de autorización (OAUTH_LOGIN_PASSWORD o ADMIN_API_KEY)</label>
      <input id="password" name="password" type="password" required autocomplete="current-password" />
      <button type="submit">Autorizar y vincular con Alexa</button>
    </form>
  </div>
</body>
</html>"""


@router.get("/authorize", response_class=HTMLResponse)
async def oauth_authorize_form(
    request: Request,
    client_id: str = Query(...),
    redirect_uri: str = Query(...),
    response_type: str = Query(default="code"),
    state: str = Query(default=""),
    scope: str = Query(default="tv:control"),
) -> HTMLResponse:
    settings: Settings = request.app.state.settings
    if not settings.smart_home_configured:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="OAUTH_CLIENT_ID y OAUTH_CLIENT_SECRET no están configurados en el servidor.",
        )
    if response_type != "code":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Solo se soporta response_type=code.")
    if not constant_time_equals(client_id.strip(), settings.oauth_client_id.strip()):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="client_id inválido.")
    if not is_allowed_redirect_uri(redirect_uri, settings):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="redirect_uri no permitido.")

    return HTMLResponse(
        content=_render_authorize_html(
            client_id=client_id.strip(),
            redirect_uri=redirect_uri.strip(),
            state=state,
            scope=scope,
        )
    )


@router.post("/authorize")
async def oauth_authorize_submit(
    request: Request,
    client_id: str = Form(...),
    redirect_uri: str = Form(...),
    state: str = Form(default=""),
    scope: str = Form(default="tv:control"),
    password: str = Form(...),
):
    settings: Settings = request.app.state.settings
    device_store = request.app.state.device_store

    if not settings.smart_home_configured or not settings.effective_oauth_password:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="OAuth 2.0 no está completamente configurado en el servidor.",
        )
    if not constant_time_equals(client_id.strip(), settings.oauth_client_id.strip()):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="client_id inválido.")
    if not is_allowed_redirect_uri(redirect_uri, settings):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="redirect_uri no permitido.")

    if not constant_time_equals(password.strip(), settings.effective_oauth_password):
        device_store.add_log(
            event_type="oauth_security",
            source="Alexa OAuth",
            success=False,
            status="INVALID_PASSWORD",
            message="Intento fallido de autorización OAuth 2.0.",
        )
        return HTMLResponse(
            status_code=status.HTTP_401_UNAUTHORIZED,
            content=_render_authorize_html(
                client_id=client_id.strip(),
                redirect_uri=redirect_uri.strip(),
                state=state,
                scope=scope,
                error_message="Clave incorrecta. Verifica tu OAUTH_LOGIN_PASSWORD o ADMIN_API_KEY.",
            ),
        )

    raw_code = secrets.token_urlsafe(32)
    device_store.store_oauth_code(
        code_hash=hash_token(raw_code),
        client_id=client_id.strip(),
        redirect_uri=redirect_uri.strip(),
        scope=scope,
        ttl_seconds=300,
    )
    device_store.add_log(
        event_type="oauth",
        source="Alexa OAuth",
        success=True,
        status="CODE_ISSUED",
        message="Código de autorización OAuth 2.0 emitido para Amazon Alexa.",
    )

    sep = "&" if "?" in redirect_uri else "?"
    params = {"code": raw_code}
    if state:
        params["state"] = state
    target = f"{redirect_uri.strip()}{sep}{urlencode(params)}"
    return RedirectResponse(url=target, status_code=status.HTTP_302_FOUND)


@router.post("/token")
async def oauth_token(
    request: Request,
    grant_type: str = Form(...),
    code: str | None = Form(default=None),
    redirect_uri: str | None = Form(default=None),
    refresh_token: str | None = Form(default=None),
    client_id: str | None = Form(default=None),
    client_secret: str | None = Form(default=None),
) -> JSONResponse:
    settings: Settings = request.app.state.settings
    device_store = request.app.state.device_store

    if not settings.smart_home_configured:
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"error": "server_error", "error_description": "OAuth no configurado"},
        )

    req_cid, req_csec = _extract_client_credentials(request, client_id, client_secret)
    if not (
        constant_time_equals(req_cid, settings.oauth_client_id.strip())
        and constant_time_equals(req_csec, settings.oauth_client_secret.strip())
    ):
        return JSONResponse(
            status_code=status.HTTP_401_UNAUTHORIZED,
            content={"error": "invalid_client", "error_description": "Credenciales OAuth inválidas"},
        )

    ttl_seconds = 3600

    if grant_type == "authorization_code":
        if not code or not redirect_uri:
            return JSONResponse(
                status_code=status.HTTP_400_BAD_REQUEST,
                content={"error": "invalid_request", "error_description": "Falta code o redirect_uri"},
            )
        consumed = device_store.consume_oauth_code(
            code_hash=hash_token(code.strip()),
            client_id=req_cid,
            redirect_uri=redirect_uri.strip(),
        )
        if consumed is None:
            return JSONResponse(
                status_code=status.HTTP_400_BAD_REQUEST,
                content={"error": "invalid_grant", "error_description": "Código inválido o expirado"},
            )
        access_tok = secrets.token_urlsafe(32)
        refresh_tok = secrets.token_urlsafe(40)
        device_store.store_oauth_tokens(
            access_token_hash=hash_token(access_tok),
            refresh_token_hash=hash_token(refresh_tok),
            client_id=req_cid,
            scope=consumed["scope"],
            ttl_seconds=ttl_seconds,
        )
        device_store.add_log(
            event_type="oauth",
            source="Alexa OAuth",
            success=True,
            status="TOKEN_ISSUED",
            message="Tokens OAuth 2.0 emitidos para vinculación Alexa Smart Home.",
        )
        return JSONResponse(
            content={
                "access_token": access_tok,
                "token_type": "Bearer",
                "expires_in": ttl_seconds,
                "refresh_token": refresh_tok,
            }
        )

    if grant_type == "refresh_token":
        if not refresh_token:
            return JSONResponse(
                status_code=status.HTTP_400_BAD_REQUEST,
                content={"error": "invalid_request", "error_description": "Falta refresh_token"},
            )
        new_access = secrets.token_urlsafe(32)
        new_refresh = secrets.token_urlsafe(40)
        rotated = device_store.rotate_oauth_refresh_token(
            old_refresh_hash=hash_token(refresh_token.strip()),
            client_id=req_cid,
            new_access_hash=hash_token(new_access),
            new_refresh_hash=hash_token(new_refresh),
            ttl_seconds=ttl_seconds,
        )
        if rotated is None:
            return JSONResponse(
                status_code=status.HTTP_400_BAD_REQUEST,
                content={"error": "invalid_grant", "error_description": "refresh_token inválido"},
            )
        return JSONResponse(
            content={
                "access_token": new_access,
                "token_type": "Bearer",
                "expires_in": ttl_seconds,
                "refresh_token": new_refresh,
            }
        )

    return JSONResponse(
        status_code=status.HTTP_400_BAD_REQUEST,
        content={"error": "unsupported_grant_type"},
    )
