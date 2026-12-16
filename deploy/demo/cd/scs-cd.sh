#!/usr/bin/env bash
# ═══════════════════════════════════════════════════════════════════
# SCS — Despliegue continuo (CD) por sondeo, modelo "pull" (estilo GitOps)
# ═══════════════════════════════════════════════════════════════════
# Lo ejecuta un temporizador systemd en la VM (ver install-cd.sh) cada 5 minutos:
#   1. Lee el último commit de la rama de despliegue en GitHub (git ls-remote).
#   2. Si ya está desplegado (/opt/scs/.deployed_sha), termina.
#   3. Consulta la API pública de GitHub: solo despliega si TODOS los checks de CI de ese
#      commit terminaron en verde. Si siguen en curso, espera al siguiente ciclo; si alguno
#      falló, no despliega (y lo registra una sola vez).
#   4. Ejecuta vm-deploy.sh, que construye las imágenes con la etiqueta del commit y
#      recrea solo los contenedores que cambian.
#
# Ventajas frente a un "push" desde GitHub Actions: la VM no abre SSH ni guarda credenciales
# de Azure en GitHub; no hay identidad de servicio que gestionar y no tiene costo.
# ═══════════════════════════════════════════════════════════════════
set -euo pipefail

CONF=/opt/scs/cd.env
[ -f "$CONF" ] && . "$CONF"
BRANCH="${SCS_CD_BRANCH:-deploy/vm-azure}"
SITE="${SCS_SITE_ADDRESS:?Falta SCS_SITE_ADDRESS en $CONF}"
APP=/opt/scs/app
STATE=/opt/scs/.deployed_sha
REJECTED=/opt/scs/.cd_rejected_sha

exec 9>/run/scs-cd.lock
flock -n 9 || { echo "Otro despliegue en curso"; exit 0; }

remote=$(git -C "$APP" ls-remote origin "refs/heads/$BRANCH" | cut -f1)
[ -n "$remote" ] || { echo "No se pudo leer la rama $BRANCH"; exit 1; }
current=$(cat "$STATE" 2>/dev/null || true)
[ "$remote" = "$current" ] && exit 0
[ "$remote" = "$(cat "$REJECTED" 2>/dev/null || true)" ] && exit 0

# owner/repo a partir del remoto (https://github.com/<owner>/<repo>.git)
slug=$(git -C "$APP" remote get-url origin | sed -E 's#^https://github.com/##; s#\.git$##')
runs=$(curl -fsS -H 'Accept: application/vnd.github+json' \
  "https://api.github.com/repos/$slug/commits/$remote/check-runs?per_page=100")
verdict=$(printf '%s' "$runs" | python3 -c '
import json, sys
d = json.load(sys.stdin)
runs = d.get("check_runs", [])
if not runs:
    print("pending"); sys.exit()
if any(r["status"] != "completed" for r in runs):
    print("pending"); sys.exit()
ok = {"success", "skipped", "neutral"}
print("green" if all(r["conclusion"] in ok for r in runs) else "red")
')

case "$verdict" in
  pending) echo "CI de ${remote:0:12} aún en curso; se reintentará"; exit 0 ;;
  red)     echo "CI de ${remote:0:12} falló: NO se despliega"; echo "$remote" > "$REJECTED"; exit 0 ;;
esac

echo "Desplegando ${remote:0:12} (antes: ${current:0:12})"
SCS_SITE_ADDRESS="$SITE" bash "$APP/deploy/demo/vm-deploy.sh" "$BRANCH"
