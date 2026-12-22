# Servidor 24/7 Gratis Para Siempre ($0/mes) — Oracle Cloud o Google Cloud

Railway tiene una prueba gratuita de 30 días ($5 de crédito). Para que tu sistema **Alexa Android TV Controller** funcione **24/7 para siempre sin pagar mensualidad**, necesitas un servidor que **nunca se duerma** (los planes gratis de Render/Koyeb se suspenden tras 15–60 min y cortan los WebSockets de tus televisores).

Las **2 únicas opciones reales $0 para siempre** con WebSockets 24/7, HTTPS automático y base de datos SQLite persistente son:

---

## Opción 1 (Recomendada #1): Oracle Cloud — Always Free
- **Costo:** $0.00 para siempre (etiqueta *Always Free*).
- **Recursos:** 1 VM Ubuntu (`VM.Standard.E2.1.Micro`, 1 GB RAM, o `Ampere A1` ARM), 50 GB disco, 10 TB tráfico/mes.
- **Cómo crear la VM (3 minutos):**
  1. Crea cuenta en [cloud.oracle.com](https://cloud.oracle.com) *(pide tarjeta solo para validar identidad, $0 cobrado)*.
  2. Ve a **Compute → Instances → Create Instance**.
  3. Imagen: **Ubuntu 22.04 / 24.04 Minimal** · Forma: **VM.Standard.E2.1.Micro (Always Free)**.
  4. Guarda la clave SSH o entra desde **Cloud Shell**.
  5. En **Virtual Cloud Network (VCN) → Security List → Ingress Rules**, abre los puertos TCP **80** y **443** para `0.0.0.0/0`.

---

## Opción 2 (Recomendada #2 si Oracle rechaza la tarjeta): Google Cloud — `e2-micro` Always Free
- **Costo:** $0.00 para siempre cumpliendo estas 4 casillas exactas:
  1. **Región:** `us-east1` (Carolina del Sur — además está pegada a tu AWS Lambda `us-east-1`, mínima latencia).
  2. **Tipo de máquina:** **`e2-micro`**.
  3. **Disco de arranque:** **`Standard Persistent Disk`** (¡NO Balanced ni SSD!), **30 GB** o menos, **Ubuntu 24.04 LTS**.
  4. **Firewall:** marca **Permitir tráfico HTTP** y **Permitir tráfico HTTPS** · Nivel de red: **Standard**.
- **Tráfico incluido:** 1 GB/mes de salida (tus 2 televisores consumen ~10 MB/mes, menos del 2%).

---

## Instalación automática en 1 comando (sirve igual en Oracle y en Google Cloud)

1. Abre la consola **SSH** de tu VM Ubuntu.
2. Ejecuta este único comando:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/haironbocio/Alexa-TV-Casa/main/deploy-free-vps/setup-vps.sh | bash
   ```
3. El instalador te pedirá tus mismas claves (las que ya tienes en Railway) y generará automáticamente un dominio HTTPS real con certificado Let's Encrypt gratis (ej. `https://34-123-45-67.sslip.io`).

---

## Paso final: cambiar la URL de Railway a tu nuevo servidor gratis (2 minutos)
Cuando `https://TU-DOMINIO/health` responda `{"status":"ok"}`:
1. **AWS Lambda (`alexa-tv-casa-bridge`):** cambia `BACKEND_BASE_URL` a `https://TU-DOMINIO`.
2. **Alexa Developer Console (`Control TV Casa` → Account Linking):** cambia `Web Authorization URI` y `Access Token URI` a `https://TU-DOMINIO/oauth/authorize` y `https://TU-DOMINIO/oauth/token`. *(Y en la Custom Skill `control android` cambia el Endpoint a `https://TU-DOMINIO/api/alexa`.)*
3. **En tus 2 televisores (`10.0.0.251` y `10.0.0.233`):** actualiza la URL del backend a `https://TU-DOMINIO`, pulsa **Registrar dispositivo** y **Activar servicio** (yo puedo hacerlo por Wi-Fi por ti en 1 minuto).
4. En la app Alexa del celular, desvincula y vuelve a vincular la Skill `Control TV Casa` una sola vez y di **"Alexa, descubre dispositivos"**.
