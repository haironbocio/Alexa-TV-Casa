# Guía v2.0 — Alexa Smart Home / Entretenimiento (Sin Rutinas y Sin Nombre de Invocación)

Esta guía configura la integración **Alexa Smart Home / Entertainment (Video)** para que puedas hablarle a tu Echo Dot de forma 100 % natural (como un Fire TV Stick):

- *"Alexa, abre YouTube"*
- *"Alexa, pon Shakira en YouTube"* / *"Alexa, busca tutorial de cocina en YouTube"*
- *"Alexa, busca Stranger Things en Netflix"* / *"Alexa, abre Disney"*
- *"Alexa, pausa"* / *"Alexa, reproduce"* / *"Alexa, adelanta"*
- *"Alexa, arriba"* / *"Alexa, abajo"* / *"Alexa, selecciona"*
- *"Alexa, sube el volumen"* / *"Alexa, pon el volumen al 60"* / *"Alexa, silencia"*

> Nota: Para encender y apagar físicamente tu televisor Samsung (`UN50U8000FPXPA`), sigue usando tu integración actual de **Samsung SmartThings** en Alexa, que controla el televisor directamente.

---

## Arquitectura v2.0

```text
Amazon Echo Dot
  -> Alexa Smart Home Skill (modo Desarrollo, sin certificación requerida)
  -> AWS Lambda (capa gratuita permanente, puente ligero ~50 líneas)
  -> Railway HTTPS (/api/smart-home + OAuth 2.0 /oauth/authorize y /oauth/token)
  -> WebSocket WSS persistente hacia el TV Box
  -> Alexa TV Controller v2.0 -> Android TV Remote v2 (127.0.0.1:6466) + Intents de búsqueda
```

---

## Paso 1 — Agregar las variables v2.0 y volumen en Railway

1. Entra a tu proyecto en **Railway** → servicio **Alexa-TV-Casa** → pestaña **Variables** → **Raw Editor**.
2. Agrega estas 4 líneas al final (genera claves aleatorias largas, nunca las compartas):

```env
OAUTH_CLIENT_ID="alexa-tv-controller-client"
OAUTH_CLIENT_SECRET="GENERA_UNA_CLAVE_SECRETA_LARGA_AQUI"
LAMBDA_SHARED_SECRET="GENERA_OTRA_CLAVE_SECRETA_LARGA_AQUI"
SMART_HOME_DEVICE_NAME="Televisor Android"
```

3. **Muy recomendado (para que el TV Box y OAuth no se borren al actualizar Railway):**
   - En Railway haz clic derecho en el lienzo → **Volume** → adjúntalo a `Alexa-TV-Casa` con ruta de montaje:
     ```text
     /app/backend/data
     ```
4. Haz clic en **Deploy** y verifica que `https://alexa-tv-casa-production.up.railway.app/health` devuelva `{"status":"ok"}`.

---

## Paso 2 — Crear la Alexa Smart Home Skill (Alexa Developer Console)

1. Ve a [Alexa Developer Console](https://developer.amazon.com/alexa/console/ask) con la **misma cuenta de Amazon** de tu Echo Dot.
2. Haz clic en **Create Skill**:
   - **Name:** `Control TV Casa`
   - **Primary locale:** `Spanish (MX)` (el mismo idioma de tu Echo Dot)
   - **Choose a type of experience:** selecciona **Smart Home**
   - **Choose a model:** **Smart Home** (y en Capabilities o tipo, asegúrate de usar Payload **v3**)
   - **Hosting services:** **Provision your own**
   - Haz clic en **Create Skill**.
3. Copia tu **Your Skill ID** (`amzn1.ask.skill.xxxxxxxx-...`) — lo vas a pegar en AWS Lambda en el Paso 3.

---

## Paso 3 — Crear el puente gratuito en AWS Lambda

1. Entra a [AWS Console](https://console.aws.amazon.com/) y arriba a la derecha selecciona la región **US East (N. Virginia) `us-east-1`** (obligatoria para skills en Norteamérica/LATAM `es-MX`).
2. Busca el servicio **Lambda** → **Create function**:
   - **Author from scratch**
   - **Function name:** `alexa-tv-casa-bridge`
   - **Runtime:** `Python 3.12`
   - Haz clic en **Create function**.
3. En la pestaña **Code**, abre `lambda_function.py`, pega el contenido completo de `aws-lambda/lambda_function.py` de este repositorio y pulsa **Deploy**.
4. En **Configuration → Environment variables → Edit**, agrega:
   - `BACKEND_BASE_URL` = `https://alexa-tv-casa-production.up.railway.app`
   - `LAMBDA_SHARED_SECRET` = *(el mismo valor exacto que pusiste en Railway)*
5. En **Configuration → General configuration → Edit**, sube el **Timeout** a `10 seconds`.
6. En la parte superior (**Function overview**) pulsa **+ Add trigger**:
   - Selecciona **Alexa Smart Home**
   - Pega tu **Skill ID** del Paso 2 (`amzn1.ask.skill....`)
   - Pulsa **Add**.
7. Copia el **Function ARN** arriba a la derecha (`arn:aws:lambda:us-east-1:...:function:alexa-tv-casa-bridge`).

---

## Paso 4 — Conectar Lambda y Account Linking en la Alexa Smart Home Skill

Vuelve a tu nueva Smart Home Skill en **Alexa Developer Console**:

1. En **Smart Home → Default endpoint**, pega el **Function ARN** de AWS Lambda y guarda (**Save**).
2. En el menú izquierdo entra a **Account Linking**:
   - Activa **Do you allow users to create an account or link to an existing account with you?**
   - **Auth Grant Type:** `Auth Code Grant`
   - **Your Web Authorization URI:**
     `https://alexa-tv-casa-production.up.railway.app/oauth/authorize`
   - **Access Token URI:**
     `https://alexa-tv-casa-production.up.railway.app/oauth/token`
   - **Your Client ID:** `alexa-tv-controller-client` (el mismo `OAUTH_CLIENT_ID` de Railway)
   - **Your Secret:** *(el mismo `OAUTH_CLIENT_SECRET` de Railway)*
   - **Your Authentication Scheme:** `Credentials in request body` (o `HTTP Basic`, ambos están soportados)
   - **Scope:** `tv:control`
   - Haz clic en **Save**.

---

## Paso 5 — Vincular en la app móvil de Alexa y agrupar con tu Echo Dot

1. Abre la app **Amazon Alexa** en tu teléfono.
2. Ve a **Más → Skills y juegos → Tus skills → Desarrollo**.
3. Abre **Control TV Casa** → pulsa **Activar para usar**.
4. Se abrirá tu página segura de inicio de sesión (`Alexa TV Controller`): ingresa tu **`ADMIN_API_KEY`** (o `OAUTH_LOGIN_PASSWORD` si definiste una aparte) y pulsa **Autorizar y vincular con Alexa**.
5. Alexa buscará dispositivos y encontrará **`Televisor Android`** (categoría TV).
6. **Truco clave para no tener que nombrar la tele:** en la app Alexa, mete tu **Echo Dot** y el dispositivo **`Televisor Android`** dentro del **mismo Grupo / Habitación** (por ejemplo, *Sala* o *Dormitorio*) y en *Dispositivos vinculados / TV* selecciona `Televisor Android`.

¡Listo! Desde ese momento solo dices:
- *"Alexa, abre YouTube"*
- *"Alexa, pon música relajante en YouTube"*
- *"Alexa, busca Stranger Things en Netflix"*
- *"Alexa, pausa"* / *"Alexa, abajo"* / *"Alexa, selecciona"* / *"Alexa, sube el volumen"*

---

## Paso 6 — Emparejar el Control Remoto Nativo en el TV Box (una sola vez)

1. Abre **Alexa TV Controller v2.0** en tu TV Box.
2. Ve a la pestaña **Permisos → 0. Control Remoto Nativo (Android TV Remote v2)**.
3. Pulsa **Iniciar emparejamiento**: aparecerá un **código PIN de 6 caracteres** oficial de Android TV en pantalla.
4. Escribe ese código de 6 caracteres en el campo PIN y pulsa **Confirmar PIN**.
5. El estado cambiará a **CONECTADO** y permanecerá activo incluso tras reiniciar el TV Box, dándote navegación D-pad real dentro de YouTube, Netflix, Disney+, Magis TV y todas tus apps.
