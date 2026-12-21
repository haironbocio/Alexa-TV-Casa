# Fase 1: Análisis de Arquitectura y Limitaciones Reales (Android 13 / TVR3 Box S)

> **Proyecto:** Alexa Android TV Controller (`com.alexatv.controller`)  
> **Fase:** 1 de 8 — Análisis de arquitectura, evaluación de transporte y verificación de limitaciones de Android 13  
> **Estado:** Documento base de diseño (sin código implementado todavía)

---

## 1. Resumen Ejecutivo

Este documento define la arquitectura técnica oficial y las limitaciones reales de hardware/software para controlar un TV Box **TVR3 Box S (Android 13)** mediante comandos de voz enviados desde un **Amazon Echo Dot**, sin depender de Amazon Fire OS ni de APIs privadas u ocultas.

### Principios de diseño adoptados

1. **Solo APIs públicas y oficialmente soportadas** en Android 13 (API 33) y Amazon Alexa Skills Kit (ASK).
2. **Sin puertos entrantes abiertos en la red doméstica ni en el TV Box**: el dispositivo Android establece una conexión saliente cifrada (`WSS`) hacia el backend.
3. **Honestidad operativa**: cada comando devuelve un resultado real (`SUCCESS`, `UNSUPPORTED`, `APP_NOT_INSTALLED`, `PERMISSION_MISSING`, `ERROR`) para que Alexa informe con precisión y nunca simule acciones que Android no ejecutó.
4. **Resiliencia en TV Box de gama de entrada**: bajo consumo de RAM, reconexión automática ante caídas de Wi-Fi y reinicio automático del servicio tras reiniciar el equipo.

---

## 2. Arquitectura Recomendada

```mermaid
flowchart LR
    U["Usuario (Voz en Español)"] --> E["Amazon Echo Dot"]
    E --> A["Amazon Alexa Cloud (Custom Skill)"]
    A -->|"HTTPS POST :443 (Firma X.509 + Timestamp)"| B["Backend FastAPI (Python 3.11+)"]
    B <-->|"WSS :443 (TLS + Bearer Device Token)"| F["Foreground Service (Alexa TV Controller)"]
    F --> D["CommandDispatcher"]
    D --> C1["AppLauncherController (PackageManager + Intent)"]
    D --> C2["AudioController (AudioManager)"]
    D --> C3["MediaController (NotificationListener + MediaSession)"]
    D --> C4["NavigationController (AccessibilityService API 33)"]
```

### Flujo síncrono de un comando de voz (End-to-End)

```mermaid
sequenceDiagram
    participant User as Usuario
    participant Echo as Amazon Echo Dot
    participant Alexa as Alexa Cloud
    participant API as Backend FastAPI (HTTPS)
    participant Box as TVR3 Box S (Android 13)

    User->>Echo: "Alexa, dile a mi tele que abra YouTube"
    Echo->>Alexa: Audio -> NLU (LaunchAppIntent, app="YouTube")
    Alexa->>API: POST /api/alexa (Headers: Signature, SignatureCertChainUrl)
    API->>API: Verifica firma X.509, timestamp <= 150s y Skill ID
    API->>Box: WSS frame {command_id, command: "OPEN_YOUTUBE", ts}
    Box->>Box: Ejecuta Intent vía PackageManager (con BAL exemption)
    Box-->>API: WSS ACK {command_id, status: "OK", detail: "YouTube abierto"}
    API-->>Alexa: JSON Speech: "Abriendo YouTube en el televisor"
    Alexa-->>Echo: Respuesta de voz (< 8s timeout de Alexa)
```

---

## 3. Análisis Real del Hardware: TVR3 Box S

Los dispositivos comercializados como **TVR3 / TVR3 Box S** suelen ser TV Box o HDMI Sticks genéricos (white-label) con características típicas de gama de entrada (frecuentemente SoC ARM Cortex-A53 Quad-Core tipo Allwinner H313 o similar, 1–2 GB RAM, 8–16 GB eMMC, Wi-Fi 2.4/5 GHz).

### Riesgos de hardware y firmware a verificar físicamente en el dispositivo

| Riesgo | Impacto técnico | Mitigación en el diseño |
|---|---|---|
| **Versión de Android "anunciada" vs. `SDK_INT` real** | Algunos TV Box económicos muestran "Android 13" en la ficha comercial o interfaz, pero internamente ejecutan un `Build.VERSION.SDK_INT` inferior (ej. API 29, 30 o 31). Si `SDK_INT < 33`, las acciones `GLOBAL_ACTION_DPAD_*` de Android 13 **no existen**. | Mostrar en el panel principal `Build.VERSION.RELEASE` y `Build.VERSION.SDK_INT` reales, e implementar comprobación en tiempo de ejecución (`Build.VERSION.SDK_INT >= 33`) con fallback limitado por `AccessibilityNodeInfo`. |
| **AOSP móvil/tablet disfrazado vs. Android TV certificado** | Muchos TV Box genéricos ejecutan AOSP estándar con launcher TV en lugar de Android TV certificado. Esto cambia qué `Intent` abre las apps (`CATEGORY_LAUNCHER` vs. `CATEGORY_LEANBACK_LAUNCHER`) y qué package names están instalados. | Detectar ambos tipos de launcher en `PackageManager` y permitir configurar/asignar manualmente el package name de cada app en la interfaz. |
| **RAM limitada (1–2 GB) y cierre agresivo en segundo plano** | Al reproducir video 4K (YouTube, Netflix), Android/OEM puede matar procesos en segundo plano. | Mantener un `ForegroundService` muy liviano (`START_STICKY`), solicitar exclusión de optimización de batería y evitar dependencias pesadas. |
| **Alimentación por puerto USB del televisor** | Si el TV Box toma energía del USB del TV, al apagar la TV el TV Box pierde electricidad y Wi-Fi; ningún comando de software podrá encenderlo. | Alimentar el TV Box con su cargador de pared (`5V/2A`) independiente. |
| **Pantallas de Ajustes recortadas por el OEM** | Algunos firmwares TV ocultan menús como *Ajustes restringidos*, *Mostrar sobre otras apps* o *Acceso a notificaciones*. | Incluir botones directos por `Intent` a cada pantalla de ajustes del sistema y documentar el fallback oficial por ADB durante la instalación inicial si el menú OEM no muestra el interruptor. |

---

## 4. Limitaciones Reales de Android 13 (API 33)

### 4.1. Restricciones transversales de Android 13

1. **Ajustes Restringidos (*Restricted Settings*) para APKs instaladas manualmente (Sideloading):**
   - A partir de Android 13 (API 33), cualquier APK instalada fuera de una tienda certificada tiene bloqueados por defecto **Accesibilidad (`AccessibilityService`)** y **Acceso a Notificaciones (`NotificationListenerService`)**.
   - Al intentar activarlos, Android muestra *"Ajuste restringido: por tu seguridad, este ajuste no está disponible"*.
   - **Solución oficial soportada:** En el TV Box, abrir *Ajustes → Aplicaciones → Alexa TV Controller → Menú (⋮) → Permitir ajustes restringidos* y luego activar Accesibilidad / Notificaciones. (También verificaremos en Fase 7 el comportamiento al instalar mediante `adb install`).

2. **Bloqueo de inicio de actividades en segundo plano (*Background Activity Launch — BAL*):**
   - Aunque la app tenga un `ForegroundService` activo e incluso un `AccessibilityService` habilitado, Android 13 **bloquea** `startActivity()` cuando la app no está visible en pantalla (`Background activity launch blocked!`).
   - **Importante:** Tener un `AccessibilityService` activo **NO** concede exención automática de BAL.
   - **Solución pública oficial en Android 13:** Conceder el permiso especial `SYSTEM_ALERT_WINDOW` (*Mostrar sobre otras aplicaciones*), que está oficialmente listado como exención de BAL en Android 13 para permitir lanzar YouTube, Netflix, Ajustes, etc. desde segundo plano.

3. **Visibilidad de paquetes (Android 11+ / API 30+):**
   - `PackageManager` oculta las aplicaciones de terceros instaladas salvo que el `AndroidManifest.xml` declare explícitamente `<queries>`.
   - **Solución:** Declarar `<queries>` para `ACTION_MAIN` con `CATEGORY_LAUNCHER` y `CATEGORY_LEANBACK_LAUNCHER`, además de los paquetes conocidos de streaming (TV y móvil).

4. **Permiso de notificaciones en tiempo de ejecución (`POST_NOTIFICATIONS` — API 33):**
   - En Android 13 es obligatorio solicitar `POST_NOTIFICATIONS` en tiempo de ejecución para que la notificación persistente del `ForegroundService` sea visible al usuario.

5. **Aranque tras reinicio (`RECEIVE_BOOT_COMPLETED`) y Foreground Service:**
   - Android 12/13 permite iniciar un `ForegroundService` desde `ACTION_BOOT_COMPLETED` como excepción oficial siempre que el usuario haya abierto la app al menos una vez.
   - Apuntaremos a `compileSdk = 34` / `targetSdk = 33` (con `minSdk = 26` para diagnóstico, optimizado para API 33) para ajustarnos exactamente a Android 13 y declarar `foregroundServiceType="connectedDevice"` / `"dataSync"` de forma limpia.

---

### 4.2. Matriz de Factibilidad Real de los 18 Comandos

| # | Comando | Implementación Oficial (API Pública) | Permisos / Requisitos | Limitaciones Reales (Sin Simulación) |
|---|---|---|---|---|
| 1 | `OPEN_YOUTUBE` | `PackageManager` (`getLeanbackLaunchIntentForPackage` → fallback `getLaunchIntentForPackage`) + `startActivity` | `<queries>` + `SYSTEM_ALERT_WINDOW` (para BAL en 2.º plano) | Soporta variantes (`com.google.android.youtube.tv`, `com.google.android.youtube`, u otra configurada manualmente). Si no existe, devuelve `APP_NOT_INSTALLED`. |
| 2 | `OPEN_NETFLIX` | Igual que arriba | `<queries>` + `SYSTEM_ALERT_WINDOW` | Soporta `com.netflix.ninja` (TV) y `com.netflix.mediaclient` (móvil/AOSP) + configurable. |
| 3 | `OPEN_DISNEY` | Igual que arriba | `<queries>` + `SYSTEM_ALERT_WINDOW` | Soporta `com.disney.disneyplus` + configurable. |
| 4 | `OPEN_PRIME_VIDEO` | Igual que arriba | `<queries>` + `SYSTEM_ALERT_WINDOW` | Soporta `com.amazon.amazonvideo.livingroom` y `com.amazon.avod.thirdpartyclient` + configurable. |
| 5 | `OPEN_SPOTIFY` | Igual que arriba | `<queries>` + `SYSTEM_ALERT_WINDOW` | Soporta `com.spotify.tv.android` y `com.spotify.music` + configurable. |
| 6 | `GO_HOME` | Primario: `AccessibilityService.performGlobalAction(GLOBAL_ACTION_HOME)`. Fallback: `Intent(ACTION_MAIN + CATEGORY_HOME)` | `AccessibilityService` (y `SYSTEM_ALERT_WINDOW` para fallback) | Confiable en Android 13; validar en el launcher específico del TVR3 Box S. |
| 7 | `GO_BACK` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_BACK)` | `AccessibilityService` | API pública estándar. |
| 8 | `OPEN_SETTINGS` | `Intent(Settings.ACTION_SETTINGS)` con `FLAG_ACTIVITY_NEW_TASK` | `SYSTEM_ALERT_WINDOW` (para BAL en 2.º plano) | Abre los ajustes registrados por el sistema del TV Box. |
| 9 | `VOLUME_UP` | `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_RAISE, FLAG_SHOW_UI)` | Ninguno especial | Controla el **volumen interno de Android**. Si el TV Box usa audio passthrough/HDMI volumen fijo hacia el televisor, el volumen de la TV no cambiará (se debe comprobar en el TVR3 Box S). |
| 10 | `VOLUME_DOWN` | `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_LOWER, FLAG_SHOW_UI)` | Ninguno especial | Misma limitación de volumen Android vs. volumen del televisor. |
| 11 | `MUTE` | `AudioManager.adjustStreamVolume(STREAM_MUSIC, ADJUST_TOGGLE_MUTE, FLAG_SHOW_UI)` | Ninguno especial | Misma limitación de volumen Android vs. volumen del televisor. |
| 12 | `PLAY_PAUSE` | Primario: `MediaSessionManager.getActiveSessions()` mediante `NotificationListenerService` (`transportControls.pause()` / `play()`). Fallback: `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY_PAUSE)`. | `BIND_NOTIFICATION_LISTENER_SERVICE` (sujeto a *Ajustes restringidos* en Android 13) | Algunas apps de streaming con reproductor propio o DRM pueden no exponer sesión estándar o ignorar eventos en segundo plano. Se probará por app en Fase 8. |
| 13 | `NAVIGATE_UP` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_DPAD_UP)` (API 33+) | `AccessibilityService` | **Requiere `SDK_INT >= 33` real**. En API < 33 solo existe fallback parcial vía `AccessibilityNodeInfo.focusSearch(FOCUS_UP)`. |
| 14 | `NAVIGATE_DOWN` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_DPAD_DOWN)` (API 33+) | `AccessibilityService` | Igual que `NAVIGATE_UP`. |
| 15 | `NAVIGATE_LEFT` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_DPAD_LEFT)` (API 33+) | `AccessibilityService` | Igual que `NAVIGATE_UP`. |
| 16 | `NAVIGATE_RIGHT` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_DPAD_RIGHT)` (API 33+) | `AccessibilityService` | Igual que `NAVIGATE_UP`. |
| 17 | `SELECT` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_DPAD_CENTER)` (API 33+) | `AccessibilityService` | **Requiere `SDK_INT >= 33` real**. Fallback en API < 33: `findFocus(FOCUS_INPUT)` + `performAction(ACTION_CLICK)`. |
| 18 | `POWER_OFF` | `AccessibilityService.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)` (y opción de `GLOBAL_ACTION_POWER_DIALOG`) | `AccessibilityService` | **Limitación estricta de Android:** `PowerManager.goToSleep()` (`DEVICE_POWER`) y `HdmiControlManager` (`@SystemApi`) NO son accesibles a apps de terceros. `GLOBAL_ACTION_LOCK_SCREEN` solo solicita bloqueo/suspensión de pantalla; apagar el televisor por HDMI-CEC depende 100 % de que el firmware del TVR3 Box S emita CEC Standby al suspenderse. Si no lo hace, la solución real de encendido/apagado de TV es hardware externo (emisor IR Wi-Fi tipo BroadLink o control CEC externo). |

---

## 5. Evaluación de Comunicación Backend ↔ Android: WebSocket vs. MQTT

Se evaluaron las dos opciones solicitadas:

| Criterio | Opción A: WebSocket Persistente (`WSS`) en FastAPI | Opción B: MQTT Seguro (`MQTTS`) con Broker |
|---|---|---|
| **Infraestructura** | Un solo servicio (FastAPI + Uvicorn) sobre puerto HTTPS `443`. | Requiere desplegar, asegurar y mantener un broker adicional (Mosquitto / EMQX / HiveMQ) + puente en FastAPI. |
| **Confirmación síncrona para Alexa (< 8 s)** | Nativa y directa: envío con `command_id` + `asyncio.Future` esperando `ACK` del TV Box (timeout 4–5 s). | Requiere implementar correlación manual en tópicos `cmd` y `ack` más latencia extra del broker. |
| **Compatibilidad Android 13** | Excelente usando **OkHttp WebSocket** (mismo cliente HTTP usado para REST, liviano, sin bugs de `PendingIntent` en Android 12/13). | Eclipse Paho Android oficial está abandonado y presenta fallos en Android 12/13 (obliga a usar forks externos o clientes más pesados). |
| **Consumo en TV Box (1–2 GB RAM)** | Muy bajo (una sola conexión TLS persistente compartida con la pila OkHttp). | Ligeramente mayor (cliente MQTT + cliente HTTP REST aparte). |
| **Semántica de control remoto** | Óptima: comandos en tiempo real sin encolar órdenes obsoletas si el dispositivo estuvo desconectado. | Las colas QoS/Retain pueden disparar comandos viejos si no se configuran con extremo cuidado. |
| **Seguridad y despliegue** | Un único certificado TLS, un único puerto `443`, autenticación unificada por Bearer Token + rotación simple. | Requiere gestionar TLS, usuarios y ACLs en dos planos distintos (FastAPI + Broker). |
| **Escalabilidad masiva (miles de dispositivos)** | Requeriría Redis Pub/Sub para múltiples workers FastAPI. | Escala horizontalmente de forma natural con el broker. |

### Decisión Arquitectónica: **Opción A — WebSocket Persistente (`WSS`) + API REST HTTPS**

Para este sistema (control doméstico en tiempo real de uno o varios TV Boxes vía Alexa), **WebSocket persistente (`WSS`) integrado en FastAPI** es la opción más sólida, segura, simple de desplegar y mantenible:

- **Endpoints REST HTTPS (gestión, registro, pruebas y auditoría):**
  - `POST /api/register` — Registro seguro del TV Box (con código de emparejamiento temporal / bootstrap secret) y emisión de `device_id` + `device_token`.
  - `POST /api/heartbeat` — Confirmación periódica de salud, IP local, versión de Android y estado de permisos del TV Box.
  - `POST /api/command` — Envío autenticado de comandos (para pruebas directas, panel o automatizaciones).
  - `GET /api/status` — Estado del servidor, dispositivos conectados en tiempo real y salud de la integración Alexa.
  - `GET /api/logs` — Consulta de los últimos eventos y comandos ejecutados (con filtros y sin exponer tokens).
  - `POST /api/alexa` — Webhook oficial de la Alexa Custom Skill con validación criptográfica.
- **Canal de comandos en tiempo real:**
  - `WSS /ws/device/{device_id}` — Conexión persistente iniciada por el `ForegroundService` de Android con `Authorization: Bearer <device_token>`, ping/pong cada 25 s, reconexión con backoff exponencial (2 s → 60 s) y escucha de `ConnectivityManager.NetworkCallback`.

---

## 6. Arquitectura de Amazon Alexa Custom Skill

### 6.1. Requisitos Oficiales Verificados

1. **Endpoint público HTTPS en puerto `443`** con certificado SSL/TLS emitido por una autoridad certificadora de confianza (ej. Let's Encrypt, Cloudflare Tunnel, Render, Railway, VPS con Caddy/Nginx). Una Alexa Skill **no puede** conectarse directamente a una IP privada local (`192.168.x.x`).
2. **Validación criptográfica obligatoria en el backend** mediante el SDK oficial de Amazon (`ask-sdk-core` + `ask-sdk-webservice-support`, clase `WebserviceSkillHandler`):
   - Validación de `SignatureCertChainUrl` (`https://s3.amazonaws.com/echo.api/...`).
   - Verificación de certificado X.509 (`echo-api.amazon.com` en SAN, vigencia y cadena).
   - Verificación de firma SHA-256 sobre el **cuerpo HTTP raw** (`await request.body()` en FastAPI, antes de parsear JSON).
   - Rechazo de timestamps con antigüedad superior a **150 segundos**.
   - Validación estricta del `applicationId` (Skill ID configurado por variable de entorno).
3. **Modelo de interacción (Idiomas `es-ES`, `es-MX` y `es-US`)**:
   - **Nombre de invocación sugerido:** `"mi tele"` (configurable en Alexa Developer Console).
   - **Uso en comando único (one-shot):** *"Alexa, dile a mi tele que abra YouTube"*, *"Alexa, dile a mi tele que suba el volumen"*.
   - **Uso en sesión abierta (modo control remoto):** *"Alexa, abre mi tele"* → Alexa mantiene la sesión abierta (`shouldEndSession = false`) y permite decir directamente *"sube"*, *"baja"*, *"selecciona"*, *"vuelve atrás"*, *"sube el volumen"*, *"abre Netflix"*, *"vuelve al inicio"*.
   - **Intents principales:** `LaunchAppIntent`, `NavigationIntent`, `VolumeIntent`, `SystemIntent`, `MediaControlIntent` (para `PLAY_PAUSE`), más los intents integrados obligatorios (`AMAZON.HelpIntent`, `AMAZON.CancelIntent`, `AMAZON.StopIntent`, `AMAZON.FallbackIntent`).

> **Nota transparente sobre invocación sin nombre de Skill:** En una *Alexa Custom Skill* siempre se requiere invocar la Skill (o crear Rutinas en la app de Alexa para frases directas como *"Alexa, abre YouTube en el televisor"*). Si más adelante se quisiera control sin nombre de invocación ni rutinas, se requeriría una *Alexa Smart Home / Video Skill*, que exige obligatoriamente **AWS Lambda + Account Linking OAuth 2.0**. La *Custom Skill* es la arquitectura correcta y oficialmente soportada para conectar directamente con nuestro backend FastAPI HTTPS.

---

## 7. Modelo de Seguridad

1. **Cero secretos en el código fuente o APK**: todas las claves del backend residen en variables de entorno (`.env` fuera del repositorio) y en Android el token de dispositivo se almacena en `EncryptedSharedPreferences` respaldado por Android Keystore.
2. **Registro controlado de dispositivos**: `POST /api/register` exige un `PAIRING_KEY` administrativo (configurado en el servidor e introducido una sola vez en la pantalla de configuración del TV Box). El servidor genera un `device_token` aleatorio de 256 bits, guarda únicamente su hash SHA-256 en base de datos (SQLite) y lo entrega una única vez al TV Box.
3. **Autorización estricta por rol**:
   - `device_token` solo permite heartbeat y conexión `WSS` para su propio `device_id`.
   - `ADMIN_API_KEY` (header `X-API-Key` o `Authorization: Bearer`) protege `POST /api/command`, `GET /api/status` y `GET /api/logs`.
   - `/api/alexa` valida firma criptográfica oficial de Amazon + `ALEXA_SKILL_ID` + lista opcional de `ALEXA_ALLOWED_USER_IDS` para que solo tu cuenta de Amazon pueda controlar el TV Box.
4. **Validación estricta y observabilidad segura**: solo se aceptan comandos de un `Enum` cerrado (los 18 comandos definidos), con rate limiting en memoria y logs sanitizados (nunca se registran tokens ni secretos).

---

## 8. Estructura del Proyecto Planificada

Alineada con la especificación del proyecto y compatible con Android Studio / Gradle:

```text
AlexaTVController/
├── android-app/
│   ├── app/
│   │   ├── build.gradle.kts
│   │   └── src/main/
│   │       ├── AndroidManifest.xml
│   │       ├── res/
│   │       └── java/com/alexatv/controller/
│   │           ├── services/       # ForegroundService, TvAccessibilityService, TvMediaNotificationListener
│   │           ├── receivers/      # BootReceiver
│   │           ├── controllers/    # CommandDispatcher, AppLauncher, Audio, Media, Navigation, Power
│   │           ├── network/        # WebSocketClient, ApiClient, DeviceConfigStore
│   │           └── ui/             # Jetpack Compose + Material 3 Dashboard, Logs, Config, AppMapping
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradle/
├── backend/
│   ├── main.py
│   ├── api/                        # Rutas REST, WebSocket y webhook /api/alexa
│   ├── services/                   # ConnectionManager, CommandService, DeviceStore, LogService
│   ├── security/                   # Tokens, hashing, dependencias Auth, verificador Alexa
│   ├── tests/                      # Pruebas pytest (API, WebSocket, seguridad, Alexa mock)
│   └── requirements.txt
├── alexa-skill/
│   ├── intents/                    # Interaction Models (es-ES, es-MX, es-US)
│   ├── handlers/                   # Handlers ASK SDK Python para cada Intent
│   └── configuration/              # skill.json y guía paso a paso de Alexa Developer Console
└── documentation/
    └── 01-arquitectura-y-limitaciones-android13.md
```

> **Nota técnica sobre `android-app/`:** En Gradle / Android Studio, los archivos Kotlin deben ubicarse dentro de `app/src/main/java/com/alexatv/controller/{services,receivers,controllers,network,ui}` para compilar limpiamente con AGP (Android Gradle Plugin) sin configuraciones frágiles. Mantendremos exactamente esos 5 paquetes lógicos solicitados.

---

## 9. Verificación del Entorno de Desarrollo Local (PC Windows)

Resultados reales comprobados en este equipo:

| Herramienta | Estado en este PC | Requerida para |
|---|---|---|
| **Python 3.11.9** | Instalado (`C:\Users\hairon\AppData\Local\Programs\Python\Python311\python.exe`) | Backend FastAPI (Fase 4), Skill handlers (Fase 5) y tests Python (Fase 8). |
| **JDK 17 (Java)** | **No encontrado** | Compilación Gradle de la app Android (Fases 2, 3, 6 y 7). |
| **Android Studio / Android SDK (`ANDROID_HOME`, `adb`)** | **No encontrado** | Compilación de APK debug/release y despliegue/depuración en TVR3 Box S por ADB Wi-Fi (Fases 2–8). |
| **Git** | **No encontrado** | Recomendado para control de versiones (opcional). |

---

## 10. Checklist de Permisos Necesarios en Android 13

| Permiso / Servicio | Tipo | Propósito |
|---|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Normal (automático) | Conexión WSS/HTTPS, detección de reconexión Wi-Fi y lectura de IP local en el panel. |
| `FOREGROUND_SERVICE` (+ `FOREGROUND_SERVICE_DATA_SYNC` / `CONNECTED_DEVICE`) | Normal | Mantener viva la conexión WebSocket en segundo plano sin que la app esté abierta en pantalla. |
| `RECEIVE_BOOT_COMPLETED` | Normal | Iniciar automáticamente el servicio receptor tras reiniciar el TV Box. |
| `WAKE_LOCK` | Normal | Evitar suspensión del socket durante ejecución breve de comandos. |
| `POST_NOTIFICATIONS` | Runtime (Android 13+) | Mostrar la notificación persistente del Foreground Service. |
| `SYSTEM_ALERT_WINDOW` | Especial (Ajustes del sistema) | **Indispensable** para exención BAL y poder abrir YouTube/Netflix/Ajustes desde segundo plano en Android 13. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Especial (Ajustes del sistema) | Reducir el riesgo de que Android 13 / OEM mate el servicio en segundo plano. |
| `BIND_ACCESSIBILITY_SERVICE` | Especial + *Ajustes restringidos* en Android 13 | Navegación D-pad (`GLOBAL_ACTION_DPAD_*`), `GO_HOME`, `GO_BACK` y `GLOBAL_ACTION_LOCK_SCREEN`. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Especial + *Ajustes restringidos* en Android 13 | Control multimedia (`PLAY_PAUSE`) sobre sesiones activas (`MediaSessionManager`). |
