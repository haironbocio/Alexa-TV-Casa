# Fase 8: Plan de Pruebas, Verificación Ejecutada y Diagnóstico de Logs

> **Regla de verificación honesta:** Este documento distingue estrictamente entre las pruebas automatizadas ya ejecutadas y aprobadas en este entorno de desarrollo, y las pruebas físicas pendientes de validar sobre tu hardware real (**TVR3 Box S + Amazon Echo Dot**).

---

## 1. Pruebas Automatizadas Ejecutadas Localmente

| Suite | Comando ejecutado | Alcance verificado |
|---|---|---|
| **Android JUnit** (`testDebugUnitTest`) | `.\gradlew.bat testDebugUnitTest` | Despacho de los 18 comandos, rechazo `INVALID_COMMAND`, propagación real de `APP_NOT_INSTALLED` y `PERMISSION_MISSING`, ejecución con `fromBackground=true`, codificación/decodificación WSS (`ProtocolCodec`), y validación HTTPS/SHA-256 de actualizaciones (`UpdateManifestParser`). |
| **Compilación Android Debug + Release** | `.\gradlew.bat assembleDebug assembleRelease` | Compilación Kotlin sin errores, R8/ProGuard minification y shrinking en Release sin errores. |
| **Backend FastAPI + WebSocket + Alexa** (`pytest`) | `.\.venv\Scripts\pytest.exe -v` | Rechazo `401` sin token, hash SHA-256 de tokens en SQLite, prevención de suplantación en heartbeat (`403`), validación estricta de los 18 comandos (`422`), WebSocket auth (`4401`), ida y vuelta completa con ACK, reconexión tras caída, actualización OTA + SHA-256, verificación criptográfica de firma Alexa (`400`), autorización de `Skill ID`/`userId` (`403`), todos los intents en español, rate limiting y logs sanitizados. |
| **Smoke test en vivo contra Uvicorn** | Servidor FastAPI real + cliente WebSocket real | Registro HTTP, conexión WebSocket real, envío de comandos con ACK real, `/api/status`, `/api/logs` y `/api/app/update-info`. |

---

## 2. Checklist de Pruebas Físicas en el TVR3 Box S + Echo Dot (A realizar al desplegar)

| # | Prueba requerida | Cómo probar | Resultado esperado | Estado actual |
|---|---|---|---|---|
| 1 | **Conexión con el backend** | En la app del TV Box: pestaña *Conexión* → registrar con `PAIRING_SECRET` → pestaña *Panel* → pulsar **Probar conexión**. | Estado **Conectado** (verde), latencia visible en ms y dispositivo `connected: true` en `GET /api/status`. | Pendiente de hardware real |
| 2 | **Recepción de comandos** | Enviar `POST /api/command` desde el PC y luego usar el Echo Dot (*"Alexa, dile a mi tele..."*). | El comando aparece al instante en el registro del Panel y devuelve `status: "OK"`. | Pendiente de hardware real |
| 3 | **Apertura de YouTube** | Decir: *"Alexa, dile a mi tele que abra YouTube"* (con la app minimizada en segundo plano). | YouTube se abre al frente; si no está instalado, Alexa responde que no está instalado. | Pendiente de hardware real |
| 4 | **Apertura de Netflix** | Decir: *"Alexa, dile a mi tele que abra Netflix"*. | Netflix se abre usando el paquete detectado o asignado manualmente en *Apps*. | Pendiente de hardware real |
| 5 | **Navegación D-pad** | Decir: *"Alexa, abre mi tele"* → *"baja"*, *"derecha"*, *"selecciona"*, *"vuelve atrás"*. | El foco se desplaza en pantalla (requiere `SDK_INT >= 33` real y `TvAccessibilityService` activo). | Pendiente de hardware real |
| 6 | **Volumen y Multimedia** | Decir: *"sube el volumen"*, *"baja el volumen"*, *"silencia"*, *"pausa"*. | Barra de volumen Android visible y cambio real (comprobar si el TV Box no usa audio passthrough fijo). | Pendiente de hardware real |
| 7 | **Reconexión tras perder Wi-Fi** | Apagar el router o desconectar Wi-Fi 30 s en el TV Box y volver a conectarlo. | El log registra `NETWORK_LOST` → `NETWORK_AVAILABLE` → `WSS_CONNECTED` automáticamente sin abrir la app. | Pendiente de hardware real |
| 8 | **Ejecución en segundo plano** | Pulsar Home en el mando del TV Box (dejar otra app abierta) y enviar *"Alexa, dile a mi tele que abra YouTube"*. | `ControllerForegroundService` recibe el frame WSS y abre YouTube gracias a `SYSTEM_ALERT_WINDOW`. | Pendiente de hardware real |
| 9 | **Reinicio del TV Box** | Desconectar/reiniciar el TVR3 Box S y esperar 60 s tras el arranque sin abrir la app manualmente. | `BootReceiver` arranca el servicio, aparece la notificación y `GET /api/status` muestra `connected: true`. | Pendiente de hardware real |
| 10 | **Actualizaciones automáticas** | Pestaña *Updates* → pulsar **Buscar ahora** (y verificar intervalo automático activado). | Consulta `GET /api/app/update-info` por HTTPS y muestra versión al día o disponible con SHA-256. | Pendiente de hardware real |

---

## 3. Cómo Diagnosticar Fallos con Logs Reales

### A. Logs en el TV Box (desde el PC vía ADB Wi-Fi)
```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb connect 192.168.1.50:5555
& $adb logcat -v time TvAccessibilityService:I TvMediaNotifListener:I BackendWebSocketClient:I DeviceConfigStore:I BootReceiver:I ActivityTaskManager:W *:S
```
- Si ves `Background activity launch blocked!` en `ActivityTaskManager`: falta conceder **Mostrar sobre otras apps (`SYSTEM_ALERT_WINDOW`)**.
- Si ves `SDK_INT=30` o `31` en el Panel: el TVR3 Box S tiene firmware anterior a Android 13 real (la navegación D-pad usará el fallback limitado por `AccessibilityNodeInfo`).
- Si ves `WSS_AUTH_REJECTED (4401)`: vuelve a registrar el TV Box en la pestaña *Conexión*.

### B. Logs en el Backend FastAPI
- Consola de Uvicorn (muestra conexiones/desconexiones WSS, firmas Alexa rechazadas y errores HTTP).
- Endpoint autenticado: `GET https://TU-DOMINIO/api/logs?limit=50`.
