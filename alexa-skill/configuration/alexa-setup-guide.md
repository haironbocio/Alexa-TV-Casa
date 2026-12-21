# Guía de Configuración de la Amazon Alexa Custom Skill

## 1. Prerrequisito obligatorio: Endpoint HTTPS público (puerto 443)

Amazon Alexa **no se comunica con IPs privadas locales** (`192.168.x.x`). Tu backend FastAPI debe estar accesible en Internet mediante HTTPS válido en el puerto `443` (por ejemplo: `https://tv.tudominio.com/api/alexa`) usando una CA de confianza:

- **Opción A (sin abrir puertos en tu router):** Cloudflare Tunnel (`cloudflared tunnel`) hacia `http://127.0.0.1:8000` en tu PC o Raspberry Pi.
- **Opción B (nube HTTPS gratuita/económica):** Render, Railway o Fly.io desplegando la carpeta `backend/`.
- **Opción C (VPS propio):** Caddy o Nginx + Let's Encrypt como reverse proxy hacia Uvicorn (`127.0.0.1:8000`).

---

## 2. Crear la Custom Skill en Alexa Developer Console

1. Entra en [developer.amazon.com/alexa/console/ask](https://developer.amazon.com/alexa/console/ask) con la **misma cuenta de Amazon** que usa tu Amazon Echo Dot.
2. Pulsa **Create Skill**:
   - **Name:** `Alexa TV Controller`
   - **Primary locale:** elige el idioma configurado en tu Echo Dot (`Spanish (ES)`, `Spanish (MX)` o `Spanish (US)`). Puedes añadir los otros dos idiomas después.
   - **Type of experience:** `Other` → **Custom**.
   - **Hosting services:** **Provision your own** (backend HTTPS propio).
3. Copia el **Skill ID** (`amzn1.ask.skill.xxxxxxxx-xxxx-...`) que aparece en la consola y pégalo en `backend/.env`:
   ```env
   ALEXA_SKILL_ID=amzn1.ask.skill.tu-skill-id
   ```

---

## 3. Importar el Interaction Model en Español

1. En el menú izquierdo de la consola, abre **Interaction Model → JSON Editor**.
2. Pega el contenido completo de:
   - `alexa-skill/intents/interaction-model-es-ES.json` (o `es-MX.json` / `es-US.json` según el idioma de tu Echo Dot).
3. Pulsa **Save Model** y luego **Build Model** hasta ver la confirmación verde.

---

## 4. Configurar el Endpoint HTTPS

1. En el menú izquierdo, abre **Endpoint → HTTPS**.
2. En **Default Region**, introduce:
   `https://TU-DOMINIO-HTTPS/api/alexa`
3. En **SSL certificate type**, selecciona:
   - **"My development endpoint is a sub-domain of a domain that has a wildcard certificate from a certificate authority"** (para Cloudflare Tunnel / Render / Railway / ngrok), **o**
   - **"My development endpoint has a certificate from a trusted certificate authority"** (para dominio propio con Let's Encrypt / Caddy).
4. Pulsa **Save Endpoints**.

---

## 5. Habilitar pruebas en tu Echo Dot (sin necesidad de publicar)

1. Abre la pestaña **Test** en Alexa Developer Console.
2. Cambia el selector superior de `Off` a **`Development`**.
3. A partir de este momento tu Echo Dot (vinculado a la misma cuenta Amazon) reconocerá la Skill inmediatamente.

### Ejemplos de comandos de voz

- **Comandos directos (one-shot):**
  - *"Alexa, dile a mi tele que abra YouTube"*
  - *"Alexa, dile a mi tele que abra Netflix"*
  - *"Alexa, dile a mi tele que suba el volumen"*
  - *"Alexa, dile a mi tele que vuelva al inicio"*
  - *"Alexa, dile a mi tele que abra los ajustes"*
- **Modo control remoto continuo (sesión abierta):**
  - *"Alexa, abre mi tele"*
  - Alexa responde: *"Control del televisor listo. ¿Qué quieres hacer?"*
  - Sin repetir el nombre de la skill, di: *"sube"*, *"baja"*, *"derecha"*, *"selecciona"*, *"vuelve atrás"*, *"pausa"*, *"sube el volumen"*, *"abre Spotify"*.
  - Para salir: *"para"* o *"cancelar"*.
- **Opcional — Frases sin nombre de invocación usando Rutinas en la app de Alexa:**
  - En la app móvil de Alexa: **Más → Rutinas → (+)**
  - **Cuando:** Voz → *"abre YouTube en el televisor"*
  - **Acción:** Personalizado → *"dile a mi tele que abra YouTube"*
  - Así podrás decir literalmente *"Alexa, abre YouTube en el televisor"* sin mencionar el nombre de invocación.
