# Fase 7: Instalación del APK, Permisos Android 13 y Configuración del TVR3 Box S

Esta guía cubre paso a paso cómo compilar el APK (Debug y Release firmado), transferirlo por Wi-Fi al TV Box **TVR3 Box S**, habilitar los permisos de **Android 13**, registrar el equipo de forma segura y activar las **actualizaciones automáticas periódicas**.

---

## 1. Compilar el APK (Debug y Release)

### Opción rápida con script PowerShell incluido

Desde PowerShell en la carpeta `AlexaTVController\documentation\scripts`:

```powershell
# Compilar solo Debug
.\build-apk.ps1 -Variant debug

# Compilar solo Release (firmado si existe android-app\keystore.properties o variables de entorno)
.\build-apk.ps1 -Variant release

# Compilar ambos y mostrar sus SHA-256
.\build-apk.ps1 -Variant both
```

### Generar una versión Release firmada de forma segura (sin contraseñas en código)

1. Crea tu almacén de claves (`keystore`) una sola vez fuera del repositorio (por ejemplo en `C:\Users\hairon\alexatv-release.jks`):
   ```powershell
   $keytool = (Get-ChildItem "$env:LOCALAPPDATA\Android\jdk-17" -Filter "keytool.exe" -Recurse | Select-Object -First 1).FullName
   & $keytool -genkeypair -v -keystore "$env:USERPROFILE\alexatv-release.jks" -keyalg RSA -keysize 2048 -validity 10000 -alias alexatv
   ```
2. Copia `android-app\keystore.properties.example` a `android-app\keystore.properties` (archivo ignorado por Git) y completa tus rutas y contraseñas, **o** pásalas como variables de entorno antes de compilar:
   ```powershell
   $env:ALEXATV_STORE_FILE = "$env:USERPROFILE\alexatv-release.jks"
   $env:ALEXATV_STORE_PASSWORD = "TU_PASSWORD_STORE"
   $env:ALEXATV_KEY_ALIAS = "alexatv"
   $env:ALEXATV_KEY_PASSWORD = "TU_PASSWORD_KEY"
   .\build-apk.ps1 -Variant release
   ```
3. Salidas generadas:
   - **Debug:** `android-app\app\build\outputs\apk\debug\app-debug.apk`
   - **Release firmado:** `android-app\app\build\outputs\apk\release\app-release.apk`

> **Importante:** Firma siempre las futuras actualizaciones con el **mismo keystore** para que el actualizador automático de Android pueda actualizar la app sin desinstalarla ni perder tu configuración.

---

## 2. Transferir e instalar el APK por Wi-Fi en el TVR3 Box S

### Método A (Recomendado): ADB por Wi-Fi con script incluido

1. En el TV Box: **Ajustes → Información del dispositivo → Número de compilación** (pulsa **OK** 7 veces para activar *Opciones de desarrollador*).
2. Entra en **Opciones de desarrollador** y activa **Depuración USB / Depuración por red (ADB)**.
3. Anota la dirección IP Wi-Fi del TV Box en **Ajustes → Red e Internet** (ej. `192.168.1.50`).
4. Desde tu PC Windows (en la misma red Wi-Fi):
   ```powershell
   cd "c:\Users\hairon\Desktop\Alexa TV Juan\AlexaTVController\documentation\scripts"
   .\deploy-wifi-adb.ps1 -TvBoxIp 192.168.1.50
   ```
   El script conecta al TV Box, muestra el **Android y `SDK_INT` reales** del dispositivo e instala la APK automáticamente.

### Método B: Transferencia Wi-Fi sin ADB ("Send Files to TV" o servidor temporal)

1. Instala **Send Files to TV** en el TV Box y en tu teléfono/PC, envía `app-release.apk` (o `app-debug.apk`) al TV Box y ábrelo desde un gestor de archivos.
2. Si Android solicita permiso para instalar desde fuentes desconocidas para el gestor de archivos, concédelo.

### Método C: Memoria USB

Copia el archivo `.apk` a un pendrive FAT32, conéctalo al puerto USB del TVR3 Box S y ábrelo desde el explorador de archivos del TV Box.

---

## 3. Habilitar los permisos de Android 13 en el TV Box

Abre **Alexa TV Controller** y entra a la pestaña **Permisos**:

1. **Permitir ajustes restringidos (Android 13 — solo si instalaste el APK manualmente fuera de ADB):**
   - Pulsa **Info de la app** → botón de menú **(⋮)** en la esquina superior derecha → **Permitir ajustes restringidos**.
2. **Notificaciones (`POST_NOTIFICATIONS`):** pulsa **Solicitar** y acepta para que el servicio persistente muestre su notificación.
3. **Mostrar sobre otras apps (`SYSTEM_ALERT_WINDOW`):** pulsa **Abrir ajuste** y activa el interruptor para **Alexa TV Controller** *(obligatorio para abrir YouTube, Netflix, Disney+, Prime Video, Spotify y Ajustes desde segundo plano)*.
4. **Excluir de optimización de batería:** pulsa **Configurar** y selecciona **Sin restricciones / Permitir**.
5. **Servicio de Accesibilidad (`TvAccessibilityService`):** pulsa **Accesibilidad** → **Alexa TV Controller** → Activar *(habilita `GO_HOME`, `GO_BACK`, navegación D-pad API 33 y `POWER_OFF`)*.
6. **Acceso a Notificaciones (`TvMediaNotificationListenerService`):** pulsa **Notificaciones** → activar **Control multimedia Alexa TV** *(mejora `PLAY_PAUSE` vía `MediaSessionManager`)*.
7. **Instalar aplicaciones desconocidas:** pulsa **Permitir** *(necesario únicamente si usarás el actualizador automático interno de APKs)*.

> **Si el firmware OEM del TVR3 Box S oculta algún menú en Ajustes:** puedes habilitar los permisos especiales de forma oficial por ADB Wi-Fi durante la puesta en marcha inicial:
> ```powershell
> adb connect 192.168.1.50:5555
> adb shell appops set com.alexatv.controller SYSTEM_ALERT_WINDOW allow
> adb shell dumpsys deviceidle whitelist +com.alexatv.controller
> adb shell settings put secure enabled_accessibility_services com.alexatv.controller/com.alexatv.controller.services.TvAccessibilityService
> adb shell settings put secure accessibility_enabled 1
> adb shell cmd notification allow_listener com.alexatv.controller/com.alexatv.controller.services.TvMediaNotificationListenerService
> ```

---

## 4. Configurar la conexión, registrar el TV Box y probar

1. Abre la pestaña **Apps** y comprueba si YouTube, Netflix, Disney+, Prime Video y Spotify aparecen como **DISPONIBLE**. Si alguna usa un paquete distinto en tu TV Box, pulsa **Elegir app** y asígnala manualmente.
2. Abre la pestaña **Comandos** y prueba localmente **Subir volumen**, **Abrir YouTube**, **Navegar abajo** y **Volver atrás** para validar que los permisos de Android 13 responden correctamente en tu TVR3 Box S.
3. Abre la pestaña **Conexión**:
   - **URL HTTPS del Backend:** escribe tu URL pública HTTPS (ej. `https://tv.tudominio.com`).
   - **Nombre del TV Box:** ej. `TVR3 Box S Salón`.
   - Mantén activo **Iniciar automáticamente al encender el TV Box**.
   - Introduce tu **`PAIRING_SECRET`** (la misma configurada en `backend/.env`).
   - Pulsa **Registrar dispositivo**.
4. Vuelve a la pestaña **Panel**:
   - Verifica que aparezca **SERVICIO ACTIVO**, **Conectado** en verde y pulsa **Probar conexión** para confirmar latencia y estado de Alexa.

---

## 5. Configurar actualizaciones automáticas periódicas

1. Abre la pestaña **Updates** en la aplicación.
2. Activa **Comprobar actualizaciones automáticamente** y elige la frecuencia deseada (**Cada 6 horas**, **Cada 12 horas**, **Cada 24 horas** o **Cada 7 días**).
3. Deja vacío el campo de URL personalizada para usar automáticamente `<URL HTTPS del Backend>/api/app/update-info`.
4. Pulsa **Guardar preferencias de actualización**.
5. Cada vez que compiles una nueva versión (incrementando `versionCode` y `versionName` en `android-app/app/build.gradle.kts`):
   - Copia el nuevo `.apk` firmado a `backend/releases/`.
   - Actualiza `backend/releases/latest.json` (usando `backend/releases/latest.json.example` como plantilla). El backend calculará el **SHA-256** automáticamente y el TV Box te notificará para descargar, verificar e instalar la actualización de forma segura.
