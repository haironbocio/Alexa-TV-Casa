#!/usr/bin/env bash
set -euo pipefail

# Instalador automático 24/7 para VPS Linux Always Free (Oracle Cloud / Google Cloud e2-micro)
# Instala Docker + Caddy (HTTPS automático con Let's Encrypt) + Backend FastAPI + SQLite persistente.

REPO_URL="${REPO_URL:-https://github.com/haironbocio/Alexa-TV-Casa.git}"
INSTALL_DIR="${INSTALL_DIR:-$HOME/Alexa-TV-Casa}"

echo "=== 1/4 Instalando Docker y utilidades ==="
sudo apt-get update -y
sudo apt-get install -y ca-certificates curl git ufw
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sudo sh
  sudo usermod -aG docker "$USER" || true
fi

echo "=== 2/4 Descargando repositorio Alexa-TV-Casa ==="
if [ -d "$INSTALL_DIR/.git" ]; then
  git -C "$INSTALL_DIR" pull --ff-only
else
  git clone "$REPO_URL" "$INSTALL_DIR"
fi

cd "$INSTALL_DIR/deploy-free-vps"

PUBLIC_IP="$(curl -4 -fsSL https://api.ipify.org || true)"
SUGGESTED_DOMAIN="${PUBLIC_IP//./-}.sslip.io"

if [ ! -f .env ]; then
  echo ""
  echo "=== 3/4 Configurando variables seguras (.env) ==="
  echo "Tu IP pública detectada: ${PUBLIC_IP:-desconocida}"
  read -r -p "Dominio HTTPS público [Enter para usar ${SUGGESTED_DOMAIN}]: " PUBLIC_DOMAIN </dev/tty
  PUBLIC_DOMAIN="${PUBLIC_DOMAIN:-$SUGGESTED_DOMAIN}"

  read -r -p "ADMIN_API_KEY: " ADMIN_API_KEY </dev/tty
  read -r -p "PAIRING_SECRET: " PAIRING_SECRET </dev/tty
  read -r -p "OAUTH_CLIENT_ID [alexa-tv-controller-client]: " OAUTH_CLIENT_ID </dev/tty
  OAUTH_CLIENT_ID="${OAUTH_CLIENT_ID:-alexa-tv-controller-client}"
  read -r -p "OAUTH_CLIENT_SECRET: " OAUTH_CLIENT_SECRET </dev/tty
  read -r -p "LAMBDA_SHARED_SECRET: " LAMBDA_SHARED_SECRET </dev/tty
  read -r -p "ALEXA_SKILL_ID (Custom Skill, opcional): " ALEXA_SKILL_ID </dev/tty
  read -r -p "SMART_HOME_DEVICE_NAME [Televisor Android]: " SMART_HOME_DEVICE_NAME </dev/tty
  SMART_HOME_DEVICE_NAME="${SMART_HOME_DEVICE_NAME:-Televisor Android}"

  cat > .env <<EOF
APP_ENV=production
PUBLIC_DOMAIN=${PUBLIC_DOMAIN}
ADMIN_API_KEY=${ADMIN_API_KEY}
PAIRING_SECRET=${PAIRING_SECRET}
OAUTH_CLIENT_ID=${OAUTH_CLIENT_ID}
OAUTH_CLIENT_SECRET=${OAUTH_CLIENT_SECRET}
LAMBDA_SHARED_SECRET=${LAMBDA_SHARED_SECRET}
ALEXA_SKILL_ID=${ALEXA_SKILL_ID}
SMART_HOME_DEVICE_NAME=${SMART_HOME_DEVICE_NAME}
ALEXA_VERIFY_SIGNATURE=true
EOF
  chmod 600 .env
fi

echo "=== 4/4 Abriendo puertos 80/443 y arrancando contenedores 24/7 ==="
sudo ufw allow 22/tcp || true
sudo ufw allow 80/tcp || true
sudo ufw allow 443/tcp || true
sudo docker compose up -d --build

DOMAIN_LINE="$(grep '^PUBLIC_DOMAIN=' .env | cut -d= -f2-)"
echo ""
echo "=========================================================="
echo "SERVIDOR 24/7 ACTIVO EN: https://${DOMAIN_LINE}"
echo "Prueba de salud: curl -s https://${DOMAIN_LINE}/health"
echo "=========================================================="
