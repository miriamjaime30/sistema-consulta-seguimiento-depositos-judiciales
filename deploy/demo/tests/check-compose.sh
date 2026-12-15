#!/usr/bin/env bash
# Verificación estática de compose.demo.yaml: "docker compose config" solo interpreta el archivo
# (no crea contenedores, redes ni volúmenes). Usa un directorio temporal con archivos VACÍOS en lugar
# de secretos y valores ficticios no sensibles para las variables obligatorias.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEMO_DIR="$(cd "$HERE/.." && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

for name in postgres_superuser_password identity_db_admin_password identity_db_password \
  judicial_db_admin_password judicial_db_password reports_db_admin_password reports_db_migrator_password \
  reports_db_password notifications_db_admin_password notifications_db_password redis_auth.conf \
  redis_password rabbitmq_app_password jwt_private_key_pem rabbitmq_defaults.conf bootstrap_admin_password; do
  : > "$WORK/$name"
done

host_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

cat > "$WORK/check.env" <<EOF
SCS_SECRETS_DIR=$(host_path "$WORK")
SCS_IMAGE_TAG=0000000
SCS_CADDY_IMAGE_TAG=0000000
SCS_SITE_ADDRESS=demo.example.invalid
SCS_JWT_ISSUER=urn:scs:demo:identity
SCS_JWT_KID=scs-demo-test
SCS_RABBITMQ_USER=scs_app
EOF

docker compose -f "$DEMO_DIR/compose.demo.yaml" --env-file "$WORK/check.env" --profile bootstrap \
  config --format json > "$WORK/config.json"

python_bin="$(command -v python3 || command -v python)"
"$python_bin" "$(host_path "$HERE/check_compose.py")" "$(host_path "$WORK/config.json")"
