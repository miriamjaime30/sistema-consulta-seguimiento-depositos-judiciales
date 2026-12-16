#!/usr/bin/env bash
# ═══════════════════════════════════════════════════════════════════
# scs-init-recovery.sh — recuperación de una inicialización incompleta y transición
# de volúmenes antiguos, SIN borrar ni sustituir PGDATA.
# ═══════════════════════════════════════════════════════════════════
# Se ejecuta a mano dentro del contenedor postgres en marcha, como el usuario postgres:
#   docker compose ... exec -u postgres postgres bash /opt/scs/scs-init-recovery.sh <modo>
#
#   verificar  Transición de un PGDATA inicializado antes de existir la marca: solo
#              ejecuta las verificaciones de 99-verify-and-clear.sh (sin secretos) y,
#              si todas pasan, crea $PGDATA/.scs-init-verified. No modifica la base.
#
# Ambos modos se niegan (código 2) si la marca ya existe, ANTES de cualquier comprobación:
# 99 sobrescribe la marca al terminar y la elimina si una verificación falla, así que sobre un
# PGDATA ya verificado "verificar" podría dejarlo sin marca (unhealthy) o fallar al escribirla.
#   reparar    PGDATA cuya inicialización quedó incompleta (sin marca): vuelve a ejecutar
#              00 + 01 + 99 contra el servidor en marcha. 01 es idempotente (CREATE ... WHERE
#              NOT EXISTS, ALTER ROLE, GRANT/REVOKE, CREATE SCHEMA IF NOT EXISTS); las
#              contraseñas de los roles quedan con los valores de /run/secrets. Las variables
#              solo existen en este proceso efímero, nunca en el del servidor.
#
# Antes de "reparar": copia en frío del volumen (README, Recuperación). El script no borra,
# no recrea y no mueve PGDATA; si algo falla, el volumen queda como estaba más lo ya aplicado
# por 01 (idempotente) y sin marca, así que el contenedor sigue "unhealthy".
# Códigos: 0 = verificado y marcado; 1 = verificación o reparación fallida; 2 = uso incorrecto o
# PGDATA ya verificado (marca presente; no se ejecuta nada).
# ═══════════════════════════════════════════════════════════════════
set -Eeuo pipefail

INIT=/docker-entrypoint-initdb.d
MODE="${1:-}"
MARKER="${PGDATA:?PGDATA no definido}/.scs-init-verified"
: "${POSTGRES_USER:?POSTGRES_USER no definido}"

case "$MODE" in
  verificar|reparar) ;;
  *) printf 'Uso: %s verificar|reparar\n' "${0##*/}" >&2; exit 2 ;;
esac

if [ "$(id -u)" != "$(stat -c %u "$PGDATA")" ]; then
  printf 'ERROR: ejecutar como el propietario de PGDATA (exec -u postgres).\n' >&2
  exit 2
fi
if [ -e "$MARKER" ]; then
  printf 'ERROR: PGDATA ya está verificado (%s); "%s" no hace nada.\n' "$MARKER" "$MODE" >&2
  exit 2
fi
if ! pg_isready -q; then
  printf 'ERROR: el servidor PostgreSQL no responde en el socket local.\n' >&2
  exit 1
fi

if [ "$MODE" = reparar ]; then
  printf 'SCS: reparación: cargando 00, ejecutando 01 y verificando con 99.\n'
  # shellcheck source=SCRIPTDIR/00-load-secrets.sh
  . "$INIT/00-load-secrets.sh"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --no-password --no-psqlrc -d postgres \
    -f "$INIT/01-init-databases.sql" >/dev/null
else
  printf 'SCS: transición: verificando el PGDATA existente sin modificar la base.\n'
fi

# 99 elimina las variables, verifica roles, bases y privilegios y solo entonces crea la marca.
# shellcheck source=SCRIPTDIR/99-verify-and-clear.sh
. "$INIT/99-verify-and-clear.sh"
