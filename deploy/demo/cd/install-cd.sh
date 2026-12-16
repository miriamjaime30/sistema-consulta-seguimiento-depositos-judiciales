#!/usr/bin/env bash
# Instala el despliegue continuo por sondeo (scs-cd.sh) como temporizador systemd.
# Uso (como root en la VM): SCS_SITE_ADDRESS=<dominio> bash install-cd.sh [rama]
set -euo pipefail
[ "$(id -u)" -eq 0 ] || { echo "Ejecutar como root"; exit 1; }
SITE="${SCS_SITE_ADDRESS:?Defina SCS_SITE_ADDRESS}"
BRANCH="${1:-deploy/vm-azure}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

install -m 0755 "$HERE/scs-cd.sh" /usr/local/sbin/scs-cd
printf 'SCS_SITE_ADDRESS=%s\nSCS_CD_BRANCH=%s\n' "$SITE" "$BRANCH" > /opt/scs/cd.env
chmod 0644 /opt/scs/cd.env
# Si la VM ya estaba desplegada antes de instalar el CD, se toma el commit actual como desplegado.
[ -f /opt/scs/.deployed_sha ] || git -C /opt/scs/app rev-parse HEAD > /opt/scs/.deployed_sha

cat > /etc/systemd/system/scs-cd.service <<'UNIT'
[Unit]
Description=SCS - despliegue continuo (sondeo de GitHub)
After=network-online.target docker.service
Wants=network-online.target

[Service]
Type=oneshot
ExecStart=/usr/local/sbin/scs-cd
Nice=10
TimeoutStartSec=45min
UNIT

cat > /etc/systemd/system/scs-cd.timer <<'UNIT'
[Unit]
Description=SCS - revisar cada 5 minutos si hay un commit nuevo con CI en verde

[Timer]
OnBootSec=3min
OnUnitActiveSec=5min
RandomizedDelaySec=30s

[Install]
WantedBy=timers.target
UNIT

systemctl daemon-reload
systemctl enable --now scs-cd.timer
systemctl list-timers scs-cd.timer --no-pager
echo "Registro: journalctl -u scs-cd -n 50"
