# Guía de Despliegue: Backend FastAPI HTTPS y Amazon Alexa Custom Skill

## 1. Preparar secretos seguros en `backend/.env`

Nunca escribas claves directamente en el código. Desde PowerShell en `AlexaTVController\backend`:

```powershell
Copy-Item .env.example .env

# Genera dos claves aleatorias de 256 bits para ADMIN_API_KEY y PAIRING_SECRET:
.\.venv\Scripts\python.exe -c "import secrets; print('ADMIN_API_KEY=' + secrets.token_urlsafe(32)); print('PAIRING_SECRET=' + secrets.token_urlsafe(32))"
```

Edita `backend\.env` y pega las claves generadas junto con tu `PUBLIC_BASE_URL` y (en el paso 4) tu `ALEXA_SKILL_ID`:

```env
APP_ENV=production
HOST=127.0.0.1
PORT=8000
ADMIN_API_KEY=<tu-clave-admin-generada>
PAIRING_SECRET=<tu-clave-pairing-generada>
PUBLIC_BASE_URL=https://tu-subdominio.ejemplo.com
ALEXA_SKILL_ID=amzn1.ask.skill.xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx
ALEXA_ALLOWED_USER_IDS=
```

---

## 2. Arrancar el Backend FastAPI

```powershell
cd "c:\Users\hairon\Desktop\Alexa TV Juan\AlexaTVController\backend"
.\.venv\Scripts\uvicorn.exe main:app --host 127.0.0.1 --port 8000
```

Verifica localmente que respondió:
```powershell
Invoke-RestMethod http://127.0.0.1:8000/health
# Debe devolver: status : ok
```

---

## 3. Exponer el Backend por HTTPS en puerto 443 (Sin abrir puertos en el router)

Amazon Alexa **exige HTTPS válido en el puerto 443 con certificado de una CA confiable**. Tres opciones limpias y seguras:

### Opción A (Más sencilla en casa — sin abrir puertos): Cloudflare Tunnel
1. Instala `cloudflared` (`winget install Cloudflare.cloudflared`).
2. Para pruebas inmediatas con HTTPS válido de CA confiable:
   ```powershell
   cloudflared tunnel --url http://127.0.0.1:8000
   ```
   Te entregará una URL temporal `https://xxxx.trycloudflare.com` (válida para Alexa y Android).
3. Para uso permanente con dominio propio, crea un **Named Tunnel** en Cloudflare Zero Trust apuntando `https://tv.tudominio.com` → `http://127.0.0.1:8000`.

### Opción B (24/7 en la nube sin dejar el PC encendido): Render / Railway / Fly.io
1. Despliega el directorio `backend/` (junto con `alexa-skill/handlers/`) usando:
   - **Build Command:** `pip install -r backend/requirements.txt`
   - **Start Command:** `uvicorn main:app --app-dir backend --host 0.0.0.0 --port $PORT`
2. Configura las variables de entorno (`ADMIN_API_KEY`, `PAIRING_SECRET`, `ALEXA_SKILL_ID`, `APP_ENV=production`, `PUBLIC_BASE_URL`) en el panel del proveedor.
3. Render/Railway/Fly proveen certificado HTTPS CA automático en el puerto `443` y soporte nativo de WebSocket `WSS`.

### Opción C (VPS Linux propio con Caddy + Let's Encrypt)
Caddyfile mínimo (gestiona TLS automático y WebSocket):
```caddy
tv.tudominio.com {
    reverse_proxy 127.0.0.1:8000
}
```

---

## 4. Configurar la Amazon Alexa Custom Skill

Sigue la guía detallada en [alexa-setup-guide.md](file:///c:/Users/hairon/Desktop/Alexa%20TV%20Juan/AlexaTVController/alexa-skill/configuration/alexa-setup-guide.md):

1. Crea una Skill **Custom → Provision your own** en Alexa Developer Console con la misma cuenta Amazon del Echo Dot.
2. Importa `alexa-skill/intents/interaction-model-es-ES.json` (o `es-MX` / `es-US`) en **Interaction Model → JSON Editor**, guarda y pulsa **Build Model**.
3. En **Endpoint → HTTPS**, configura `https://TU-DOMINIO/api/alexa` y selecciona certificado de CA confiable / subdominio wildcard.
4. Copia el **Skill ID** (`amzn1.ask.skill...`) a `backend/.env` (`ALEXA_SKILL_ID=...`) y reinicia Uvicorn.
5. Activa **Test → Development** en la consola.

---

## 5. Prueba rápida desde tu PC antes de hablarle al Echo Dot

Una vez que el TV Box esté registrado y aparezca **Conectado** en la app Android:

```powershell
$headers = @{ Authorization = "Bearer TU_ADMIN_API_KEY" }

# 1. Ver estado del TV Box conectado
Invoke-RestMethod -Uri "https://TU-DOMINIO/api/status" -Headers $headers

# 2. Enviar comando real de prueba (ej. subir volumen o abrir YouTube)
$body = @{ command = "VOLUME_UP"; source = "PruebaPC" } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "https://TU-DOMINIO/api/command" -Headers $headers -ContentType "application/json" -Body $body

# 3. Revisar logs en el backend
Invoke-RestMethod -Uri "https://TU-DOMINIO/api/logs?limit=10" -Headers $headers
```
