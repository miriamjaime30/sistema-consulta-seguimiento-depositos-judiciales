#!/usr/bin/env bash
# ═══════════════════════════════════════════════════════════════════
# SCS — Despliegue completo en una VM Ubuntu 24.04 con Docker (como root)
# ═══════════════════════════════════════════════════════════════════
# Demostración académica. No es un sistema oficial.
#
# Automatiza las secciones 3 a 8 de README.md en una sola VM: construye las
# imágenes EN la VM (Maven y Node dentro de contenedores, sin instalar JDK ni
# Node en el host), genera los secretos que falten, escribe demo.env y arranca
# la pila en el orden que exige README.md (datos → verificación → servicios).
#
# Uso:
#   sudo SCS_SITE_ADDRESS=<dominio> bash vm-deploy.sh [rama]
# Variables opcionales: SCS_REPO_URL, SCS_COMPOSE_EXTRA (p. ej. compose.vm-4gb.yaml).
# Es idempotente: no sobrescribe secretos existentes ni borra volúmenes.
# ═══════════════════════════════════════════════════════════════════
set -euo pipefail

BRANCH="${1:-deploy/vm-azure}"
REPO_URL="${SCS_REPO_URL:-https://github.com/miriamjaime30/sistema-consulta-seguimiento-depositos-judiciales.git}"
SITE="${SCS_SITE_ADDRESS:?Defina SCS_SITE_ADDRESS (dominio sin https://)}"
APP=/opt/scs/app
SECRETS=/opt/scs/secrets
EXTRA="${SCS_COMPOSE_EXTRA:-compose.vm-4gb.yaml}"

log() { printf '\n== %s\n' "$*"; }

[ "$(id -u)" -eq 0 ] || { echo "Ejecutar como root"; exit 1; }
command -v docker >/dev/null || { echo "Falta Docker"; exit 1; }

log "Código ($BRANCH)"
install -d -o root -g root -m 0755 /opt/scs
if [ -d "$APP/.git" ]; then
  git -C "$APP" fetch --quiet origin "$BRANCH"
  git -C "$APP" checkout --quiet -B "$BRANCH" "origin/$BRANCH"
  git -C "$APP" reset --quiet --hard "origin/$BRANCH"
else
  git clone --quiet --branch "$BRANCH" "$REPO_URL" "$APP"
fi
cd "$APP"
SHA=$(git rev-parse --short=12 HEAD)
echo "commit $SHA"
chown root:root docker/postgres/*.sh docker/postgres/*.sql
chmod 0444 docker/postgres/00-load-secrets.sh docker/postgres/01-init-databases.sql \
  docker/postgres/99-verify-and-clear.sh docker/postgres/scs-init-recovery.sh

log "Compilación de los servicios Java (Maven en contenedor, sin pruebas: la CI las ejecuta)"
docker volume create scs-build-m2 >/dev/null
for s in identity-service judicial-service reports-service api-gateway; do
  if docker image inspect "scs/$s:$SHA" >/dev/null 2>&1; then echo "$s: imagen ya construida"; continue; fi
  docker run --rm -v "$APP/services/$s":/src -v scs-build-m2:/root/.m2 -w /src \
    -e MAVEN_OPTS="-Xmx768m" maven:3.9-eclipse-temurin-21 \
    mvn -B -q -ntp -DskipTests package
  docker build -q -f Dockerfile.backend --build-arg SERVICE="$s" -t "scs/$s:$SHA" "services/$s"
  echo "$s: OK"
done

log "Frontend"
if ! docker image inspect "scs/frontend:$SHA" >/dev/null 2>&1; then
  docker run --rm -v "$APP/frontend":/src -w /src node:22-alpine sh -c 'npm ci --no-audit --no-fund && npm run build'
  docker build -q -t "scs/frontend:$SHA" frontend
fi

log "Caddy con límite de peticiones"
docker image inspect "scs/caddy-ratelimit:$SHA" >/dev/null 2>&1 || \
  docker build -q -t "scs/caddy-ratelimit:$SHA" deploy/demo/caddy

log "Secretos (no se sobrescriben los existentes; no se imprime ningún valor)"
RMQ_USER=scs_app
( set -eu; umask 077
  install -d -o root -g root -m 0700 "$SECRETS"; cd "$SECRETS"
  gen() { [ -e "$1" ] || printf '%s' "$(openssl rand -hex 32)" > "$1"; }
  for f in postgres_superuser_password identity_db_admin_password identity_db_password judicial_db_admin_password \
           judicial_db_password reports_db_admin_password reports_db_migrator_password reports_db_password \
           notifications_db_admin_password notifications_db_password redis_password rabbitmq_app_password; do gen "$f"; done
  [ -e redis_auth.conf ] || printf 'requirepass %s\n' "$(cat redis_password)" > redis_auth.conf
  [ -e rabbitmq_defaults.conf ] || \
    printf 'default_user = %s\ndefault_pass = %s\n' "$RMQ_USER" "$(cat rabbitmq_app_password)" > rabbitmq_defaults.conf
  [ -e jwt_private_key_pem ] || openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out jwt_private_key_pem 2>/dev/null
  chown 0:0 postgres_superuser_password;                 chmod 0400 postgres_superuser_password
  for f in identity_db_admin_password identity_db_password judicial_db_admin_password judicial_db_password \
           reports_db_migrator_password reports_db_password; do chown 70:10001 "$f"; chmod 0440 "$f"; done
  for f in reports_db_admin_password notifications_db_admin_password notifications_db_password; do chown 70:70 "$f"; chmod 0400 "$f"; done
  chown 999:1000 redis_auth.conf;        chmod 0400 redis_auth.conf
  chown 999:10001 redis_password;        chmod 0440 redis_password
  chown 100:101 rabbitmq_defaults.conf;  chmod 0400 rabbitmq_defaults.conf
  chown 0:10001 rabbitmq_app_password;   chmod 0440 rabbitmq_app_password
  chown 10001:10001 jwt_private_key_pem; chmod 0400 jwt_private_key_pem
)

log "demo.env"
ENVF="$APP/deploy/demo/demo.env"
KID=$( [ -f /opt/scs/jwt_kid ] && cat /opt/scs/jwt_kid || { k="scs-demo-$(date -u +%Y%m%d)"; echo "$k" > /opt/scs/jwt_kid; echo "$k"; } )
PG_RESTART=no
[ -f /opt/scs/.pg-verified ] && PG_RESTART=unless-stopped
cat > "$ENVF" <<EOF
SCS_IMAGE_TAG=$SHA
SCS_CADDY_IMAGE_TAG=$SHA
SCS_SITE_ADDRESS=$SITE
SCS_JWT_ISSUER=urn:scs:demo:identity
SCS_JWT_KID=$KID
SCS_RABBITMQ_USER=$RMQ_USER
SCS_SECRETS_DIR=$SECRETS
SCS_PG_RESTART=$PG_RESTART
SCS_JUDICIAL_DISTRICT_CODE=DEMO
SCS_BOOTSTRAP_ADMIN_USERNAME=${SCS_BOOTSTRAP_ADMIN_USERNAME:-}
SCS_BOOTSTRAP_ADMIN_CORREO=${SCS_BOOTSTRAP_ADMIN_CORREO:-}
SCS_BOOTSTRAP_ADMIN_NOMBRES=${SCS_BOOTSTRAP_ADMIN_NOMBRES:-}
SCS_BOOTSTRAP_ADMIN_APELLIDOS=${SCS_BOOTSTRAP_ADMIN_APELLIDOS:-}
EOF
chmod 0640 "$ENVF"

cd "$APP/deploy/demo"
C=(docker compose -f compose.demo.yaml)
[ -n "$EXTRA" ] && C+=(-f "$EXTRA")
C+=(--env-file demo.env)
"${C[@]}" config --quiet

log "Datos: postgres, redis, rabbitmq"
"${C[@]}" up -d postgres redis rabbitmq
for i in $(seq 1 60); do
  st=$(docker inspect --format '{{.State.Health.Status}}' "$("${C[@]}" ps -q postgres)" 2>/dev/null || echo none)
  [ "$st" = healthy ] && break
  sleep 5
done
[ "$st" = healthy ] || { echo "postgres no quedó healthy; ver README §11 (no borrar el volumen)"; "${C[@]}" logs --tail=80 postgres; exit 1; }
if [ ! -f /opt/scs/.pg-verified ]; then
  touch /opt/scs/.pg-verified
  sed -i 's/^SCS_PG_RESTART=.*/SCS_PG_RESTART=unless-stopped/' demo.env
  "${C[@]}" up -d postgres
fi

log "Servicios"
"${C[@]}" up -d
"${C[@]}" ps
git -C "$APP" rev-parse HEAD > /opt/scs/.deployed_sha
echo
echo "Listo: https://$SITE  (commit $SHA)"
