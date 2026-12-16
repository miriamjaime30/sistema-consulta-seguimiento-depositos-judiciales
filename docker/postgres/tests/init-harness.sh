#!/usr/bin/env bash
# Arnés que se ejecuta DENTRO de un contenedor efímero de la imagen oficial de PostgreSQL
# (lo invoca run-init-tests.sh). Reproduce los montajes previstos para la demo:
# secretos individuales en /run/secrets (UID 70, 0400) y scripts de init sin bit de
# ejecución (0444). Los valores son fijos de prueba, no secretos.
# Uso: init-harness.sh <caso>   (acciones opcionales en SCS_ACTIONS, separadas por comas)
#   Casos de primera inicialización (PGDATA vacío):
#     ok                inicialización completa
#     missing           falta reports_db_migrator_password
#     exec00 / exec99   00 o 99 montado como ejecutable
#     sqlmissing        sin 00 (variables ausentes): 01 debe fallar con un error SQL
#     fail_mid01        01 se interrumpe antes de la sección 3 (roles y bases creados, REVOKE sin aplicar)
#     tamper_public     un script intermedio devuelve CONNECT a PUBLIC en judicial_db
#     tamper_createdb   un script intermedio da CREATEDB a identity_app
#     tamper_superuser  un script intermedio da SUPERUSER a judicial_app
#     tamper_schema     un script intermedio cambia el propietario del esquema reports
#   existing            arranca un PGDATA ya inicializado (volumen persistente) y aplica SCS_ACTIONS:
#     strip_marker        borra la marca (simula un volumen anterior a la marca)
#     sentinel_create     crea la tabla scs_sentinel en la base postgres
#     recover_verificar   scs-init-recovery.sh verificar
#     recover_reparar     scs-init-recovery.sh reparar
#     tamper_public_connect   devuelve CONNECT a PUBLIC en judicial_db (una verificación de 99 fallaría)
#     untamper_public_connect revoca de nuevo ese CONNECT
# Variables: SCS_HEALTHCHECK = comando del healthcheck de compose.demo.yaml (se ejecuta tal cual).
set -euo pipefail

CASE="${1:?caso requerido}"
ACTIONS="${SCS_ACTIONS:-}"
HEALTHCHECK="${SCS_HEALTHCHECK:?SCS_HEALTHCHECK requerido}"
INIT=/docker-entrypoint-initdb.d
SRC=/src
MARKER="$PGDATA/.scs-init-verified"
export POSTGRES_USER=postgres

mkdir -p /run/secrets /opt/scs
for name in postgres_superuser_password identity_db_admin_password identity_db_password \
  judicial_db_admin_password judicial_db_password reports_db_admin_password \
  reports_db_migrator_password reports_db_password notifications_db_admin_password \
  notifications_db_password; do
  printf 'valor-de-prueba-%s' "$name" > "/run/secrets/$name"
  chown 70:70 "/run/secrets/$name"
  chmod 0400 "/run/secrets/$name"
done
chown 0:0 /run/secrets/postgres_superuser_password   # solo lo lee root antes de gosu
[ "$CASE" = missing ] && rm /run/secrets/reports_db_migrator_password

mode00=0444; mode99=0444
[ "$CASE" = exec00 ] && mode00=0555
[ "$CASE" = exec99 ] && mode99=0555
if [ "$CASE" != sqlmissing ]; then
  install -o 0 -g 0 -m "$mode00" "$SRC/00-load-secrets.sh" "$INIT/00-load-secrets.sh"
fi
if [ "$CASE" = fail_mid01 ]; then
  # 01 real hasta justo antes de "3. Aislamiento" y después un error: estado parcial persistente.
  { awk '/^-- 3\. Aislamiento/ { exit } { print }' "$SRC/01-init-databases.sql"
    printf 'SELECT 1/0 AS fallo_simulado_a_mitad_de_01;\n'; } > /tmp/01-parcial.sql
  install -o 0 -g 0 -m 0444 /tmp/01-parcial.sql "$INIT/01-init-databases.sql"
else
  install -o 0 -g 0 -m 0444 "$SRC/01-init-databases.sql" "$INIT/01-init-databases.sql"
fi
tamper=''
case "$CASE" in
  tamper_public)    tamper='GRANT CONNECT ON DATABASE judicial_db TO PUBLIC;' ;;
  tamper_createdb)  tamper='ALTER ROLE identity_app CREATEDB;' ;;
  tamper_superuser) tamper='ALTER ROLE judicial_app SUPERUSER;' ;;
  tamper_schema)    tamper='\connect reports_db
ALTER SCHEMA reports OWNER TO reports_admin;' ;;
esac
if [ -n "$tamper" ]; then
  printf '%s\n' "$tamper" > /tmp/50-tamper.sql
  install -o 0 -g 0 -m 0444 /tmp/50-tamper.sql "$INIT/50-tamper.sql"
fi
install -o 0 -g 0 -m "$mode99" "$SRC/99-verify-and-clear.sh" "$INIT/99-verify-and-clear.sh"
install -o 0 -g 0 -m 0444 "$SRC/scs-init-recovery.sh" /opt/scs/scs-init-recovery.sh

export POSTGRES_PASSWORD_FILE=/run/secrets/postgres_superuser_password
docker-entrypoint.sh postgres > /tmp/pg.log 2>&1 &
PID=$!

report_log() {
  grep -E 'ERROR|sourcing|running|init process complete|Skipping initialization|SCS:|  - ' /tmp/pg.log \
    | sed 's/^/LOG: /' || true
}
psql_su() { gosu postgres psql -tA -U postgres --no-psqlrc "$@"; }
health() { if sh -c "$HEALTHCHECK" >/dev/null 2>&1; then echo ok; else echo fail; fi; }
legacy_health() { if pg_isready -U postgres -d postgres -h 127.0.0.1 >/dev/null 2>&1; then echo ok; else echo fail; fi; }

for _ in $(seq 1 120); do
  if ! kill -0 "$PID" 2>/dev/null; then
    rc=0; wait "$PID" || rc=$?
    report_log
    echo "RESULT entrypoint_exit=$rc"
    echo "RESULT entrypoint_failed=$([ "$rc" -ne 0 ] && echo yes || echo no)"
    echo "RESULT server_running=no"
    echo "RESULT pgdata_initialized=$([ -f "$PGDATA/PG_VERSION" ] && echo yes || echo no)"
    echo "RESULT marker=$([ -e "$MARKER" ] && echo yes || echo no)"
    # Si el entrypoint falla tras arrancar el servidor temporal (solo socket), ese proceso queda vivo
    # dentro del arnés; en un contenedor real muere con PID 1. Se detiene como una caída (immediate).
    if gosu postgres pg_ctl -D "$PGDATA" status >/dev/null 2>&1; then temp=yes; else temp=no; fi
    if [ "$CASE" = sqlmissing ]; then
      [ "$temp" = yes ] || gosu postgres pg_ctl -D "$PGDATA" -o "-c listen_addresses=''" -w start >/dev/null
      temp=yes
      sqlrc=0
      gosu postgres psql -v ON_ERROR_STOP=1 --username postgres --no-psqlrc -q \
        -f "$INIT/01-init-databases.sql" >/tmp/sql.log 2>&1 || sqlrc=$?
      echo "RESULT sql_without_variables_exit=$sqlrc"
      echo "RESULT sql_reported_missing=$(grep -c 'Required environment variable .* is missing' /tmp/sql.log || true)"
      echo "RESULT roles_after_sql=$(psql_su -c "SELECT count(*) FROM pg_roles WHERE rolname LIKE '%\_admin' OR rolname LIKE '%\_app'")"
    fi
    [ "$temp" = yes ] && gosu postgres pg_ctl -D "$PGDATA" -m immediate -w stop >/dev/null 2>&1 || true
    exit 0
  fi
  if grep -qE 'init process complete|Skipping initialization' /tmp/pg.log \
     && pg_isready -q -h /var/run/postgresql; then
    break
  fi
  sleep 1
done

report_log
echo "RESULT entrypoint_exit=running"
echo "RESULT server_running=yes"
echo "RESULT init_skipped=$(grep -q 'Skipping initialization' /tmp/pg.log && echo yes || echo no)"
echo "RESULT server_uid=$(awk '/^Uid/{print $2}' "/proc/$PID/status")"
echo "RESULT legacy_health_before=$(legacy_health)"
echo "RESULT health_before=$(health)"
marker_sha() { if [ -e "$MARKER" ]; then sha256sum "$MARKER" | cut -c1-16; else echo none; fi; }
MARKER_SHA_BEFORE="$(marker_sha)"

IFS=',' read -r -a actions <<<"$ACTIONS"
for action in "${actions[@]}"; do
  case "$action" in
    strip_marker) gosu postgres rm -f "$MARKER" ;;
    tamper_public_connect) psql_su -q -c 'GRANT CONNECT ON DATABASE judicial_db TO PUBLIC;' >/dev/null ;;
    untamper_public_connect) psql_su -q -c 'REVOKE CONNECT ON DATABASE judicial_db FROM PUBLIC;' >/dev/null ;;
    sentinel_create) psql_su -q -c 'CREATE TABLE scs_sentinel (creado timestamptz DEFAULT now()); INSERT INTO scs_sentinel DEFAULT VALUES;' >/dev/null ;;
    recover_verificar|recover_reparar)
      mode="${action#recover_}"; rrc=0
      gosu postgres bash /opt/scs/scs-init-recovery.sh "$mode" > "/tmp/recovery-$mode.log" 2>&1 || rrc=$?
      sed "s/^/LOG: recovery-$mode: /" "/tmp/recovery-$mode.log"
      echo "RESULT recovery_${mode}_exit=$rrc"
      ;;
    '') ;;
    *) echo "RESULT accion_desconocida=$action"; exit 2 ;;
  esac
done

echo "RESULT health=$(health)"
echo "RESULT marker=$([ -e "$MARKER" ] && echo yes || echo no)"
# Marca intacta: existía antes de las acciones y su contenido (sha256) no ha cambiado.
echo "RESULT marker_unchanged=$([ "$MARKER_SHA_BEFORE" != none ] && [ "$(marker_sha)" = "$MARKER_SHA_BEFORE" ] && echo yes || echo no)"
echo "RESULT server_password_vars=$(gosu postgres cat "/proc/$PID/environ" | tr '\0' '\n' | cut -d= -f1 | grep -cE 'PASSWORD|_PASS$' || true)"
procs=0
for e in /proc/[0-9]*/environ; do
  # Sin "grep -q" al final de una tubería: con pipefail, SIGPIPE podría producir un falso negativo.
  values="$(gosu postgres cat "$e" 2>/dev/null | tr '\0' '\n')" || true
  if grep -q 'valor-de-prueba-' <<<"$values"; then procs=$((procs + 1)); fi
done
echo "RESULT processes_with_secret_values=$procs"
echo "RESULT roles=$(psql_su -c "SELECT count(*) FROM pg_roles WHERE rolname IN ('identity_admin','identity_app','judicial_admin','judicial_app','reports_admin','reports_owner','reports_migrator','reports_app','notifications_admin','notifications_app')")"
echo "RESULT databases=$(psql_su -c "SELECT count(*) FROM pg_database WHERE datname IN ('identity_db','judicial_db','reports_db','notifications_db')")"
echo "RESULT public_connect_dbs=$(psql_su -c "SELECT count(*) FROM pg_database d WHERE datname IN ('identity_db','judicial_db','reports_db','notifications_db') AND (datacl IS NULL OR EXISTS (SELECT 1 FROM aclexplode(datacl) a WHERE a.grantee = 0 AND a.privilege_type = 'CONNECT'))")"
echo "RESULT sentinel=$(psql_su -c "SELECT CASE WHEN to_regclass('public.scs_sentinel') IS NULL THEN 'no' ELSE 'yes' END")"
gosu postgres pg_ctl -D "$PGDATA" -m fast -w stop >/dev/null
