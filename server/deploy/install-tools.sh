#!/usr/bin/env bash
# Run as root from a checkout of the repo: bash server/deploy/install-tools.sh
set -euo pipefail
SRC="$(cd "$(dirname "$0")/.." && pwd)"; APP=/opt/kinetic/server; DATA=/var/lib/kinetic-tools; VENV=/opt/kinetic/tools-venv
test -f "$APP/.env" || { echo "No $APP/.env - is the API installed somewhere else?"; exit 1; }
apt-get update && apt-get install -y ffmpeg python3-venv curl
tar -czf "/root/kinetic-server-backup-$(date +%s).tgz" -C "$APP" src
mkdir -p "$APP/tools" "$APP/sql" "$DATA/models" "$DATA/jobs"
cp "$SRC"/src/*.js "$APP/src/"; cp "$SRC"/tools/worker.py "$APP/tools/"; cp "$SRC"/sql/*.sql "$APP/sql/"; cp "$SRC/package.json" "$APP/"
(cd "$APP" && npm install --omit=dev)
python3 -m venv "$VENV"
"$VENV/bin/pip" install --upgrade pip
"$VENV/bin/pip" install torch torchvision --index-url https://download.pytorch.org/whl/cpu
"$VENV/bin/pip" install spandrel "rembg[cpu]" transformers pillow numpy
BASE=https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0
for m in realesr-animevideov3.pth realesr-general-x4v3.pth; do curl -fL -o "$DATA/models/$m" "$BASE/$m"; done
chown -R kinetic:kinetic "$DATA"
mkdir -p /etc/systemd/system/kinetic-api.service.d
printf '[Service]\nReadWritePaths=%s\nEnvironment=TOOLS_DIR=%s\nEnvironment=U2NET_HOME=%s/models\n' "$DATA" "$DATA" "$DATA" > /etc/systemd/system/kinetic-api.service.d/tools.conf
DB="$(grep '^DATABASE_URL=' "$APP/.env" | cut -d= -f2-)"
psql "$DB" -v ON_ERROR_STOP=1 -f "$APP/sql/006_templates.sql" -f "$APP/sql/007_template_categories.sql"
systemctl daemon-reload && systemctl restart kinetic-api
sleep 3; curl -fsS http://127.0.0.1:8080/health && echo && echo "Tools are installed."
