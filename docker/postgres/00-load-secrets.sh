# shellcheck shell=bash
# ═══════════════════════════════════════════════════════════════════
# 00-load-secrets.sh — carga temporal de contraseñas para 01-init-databases.sql
# ═══════════════════════════════════════════════════════════════════
# docker-entrypoint.sh de la imagen oficial de PostgreSQL CARGA (". archivo") los
# *.sh de /docker-entrypoint-initdb.d que NO son ejecutables, en su propio shell,
# como el usuario postgres (UID 70), después de initdb y con el servidor temporal
# ya iniciado (solo socket local). Solo así los "export" llegan a los \getenv de
# 01-init-databases.sql. Por eso este archivo debe montarse SIN bit de ejecución
# (p. ej. root:root 0444).
#
# Cada contraseña se lee de un archivo individual en /run/secrets (secreto montado
# archivo por archivo, legible por UID 70). Nunca se imprimen valores.
# 99-verify-and-clear.sh elimina estas variables antes de "exec postgres" y
# verifica que la inicialización quedó completa.
# Solo se ejecuta con un PGDATA vacío (primera inicialización).
# ═══════════════════════════════════════════════════════════════════

case "${0##*/}" in
  00-load-secrets.sh)
    printf 'ERROR: 00-load-secrets.sh se ejecutó como programa; debe montarse sin bit de ejecución para que docker-entrypoint.sh lo cargue.\n' >&2
    exit 1
    ;;
esac

if [ ! -f /docker-entrypoint-initdb.d/99-verify-and-clear.sh ] || [ -x /docker-entrypoint-initdb.d/99-verify-and-clear.sh ]; then
  printf 'ERROR: falta 99-verify-and-clear.sh o es ejecutable; sin él las contraseñas quedarían en el entorno del servidor.\n' >&2
  exit 1
fi

# Variable esperada por 01-init-databases.sql : archivo en /run/secrets
for _scs_pair in \
  IDENTITY_DB_ADMIN_PASSWORD:identity_db_admin_password \
  IDENTITY_DB_PASSWORD:identity_db_password \
  JUDICIAL_DB_ADMIN_PASSWORD:judicial_db_admin_password \
  JUDICIAL_DB_PASSWORD:judicial_db_password \
  REPORTS_DB_ADMIN_PASSWORD:reports_db_admin_password \
  REPORTS_DB_MIGRATOR_PASSWORD:reports_db_migrator_password \
  REPORTS_DB_PASSWORD:reports_db_password \
  NOTIFICATIONS_DB_ADMIN_PASSWORD:notifications_db_admin_password \
  NOTIFICATIONS_DB_PASSWORD:notifications_db_password
do
  _scs_file="/run/secrets/${_scs_pair#*:}"
  if [ ! -f "$_scs_file" ] || [ ! -r "$_scs_file" ] || [ ! -s "$_scs_file" ]; then
    printf 'ERROR: secreto requerido ausente, vacío o ilegible por UID %s: %s\n' "$(id -u)" "${_scs_pair#*:}" >&2
    exit 1
  fi
  export "${_scs_pair%%:*}=$(< "$_scs_file")"
done
unset _scs_pair _scs_file
