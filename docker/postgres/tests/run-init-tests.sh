#!/usr/bin/env bash
# Pruebas de 00-load-secrets.sh, 01-init-databases.sql, 99-verify-and-clear.sh y
# scs-init-recovery.sh con la imagen oficial de PostgreSQL.
# - Imagen por defecto: la referencia EXACTA (con digest) de deploy/demo/compose.demo.yaml.
# - Healthcheck: el comando exacto de compose.demo.yaml, ejecutado dentro del contenedor.
# - Primera inicialización: contenedores efímeros (--rm, --network none, PGDATA en tmpfs).
# - Reinicio y recuperación: volúmenes PROPIOS con nombre único y etiqueta scs.test=init-harness,
#   creados aquí y eliminados al terminar (trap). No usa Compose ni toca otros recursos.
# Uso: docker/postgres/tests/run-init-tests.sh [imagen]
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PG_DIR="$(cd "$HERE/.." && pwd)"
COMPOSE="$(cd "$HERE/../../../deploy/demo" && pwd)/compose.demo.yaml"

host_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
python_bin=''
for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import yaml' >/dev/null 2>&1; then
    python_bin="$(command -v "$candidate")"; break
  fi
done
[ -n "$python_bin" ] || { echo "ERROR: se necesita Python con PyYAML para leer compose.demo.yaml" >&2; exit 1; }
compose_field() { # campo: image | healthcheck
  "$python_bin" -c '
import sys, yaml
pg = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))["services"]["postgres"]
if sys.argv[2] == "image":
    print(pg["image"])
else:
    test = pg["healthcheck"]["test"]
    assert test[0] == "CMD-SHELL" and "$" not in test[1], "healthcheck inesperado"
    print(test[1])
' "$(host_path "$COMPOSE")" "$1"
}

IMAGE="${1:-$(compose_field image)}"
HEALTHCHECK="$(compose_field healthcheck)"
echo "Imagen solicitada: $IMAGE"
echo "Imagen resuelta: $(docker image inspect --format '{{.Id}} {{join .RepoDigests ","}}' "$IMAGE")"
echo "Healthcheck (compose): $HEALTHCHECK"

RUN_ID="scs-inittest-$(date +%Y%m%d%H%M%S)-$$"
VOLUMES=()
cleanup() {
  local v
  for v in "${VOLUMES[@]}"; do docker volume rm -f "$v" >/dev/null 2>&1 || true; done
}
trap cleanup EXIT
# Se llama SIN sustitución de comandos: así VOLUMES se actualiza en este shell y el trap la ve.
new_volume() { # nombre-completo
  if docker volume inspect "$1" >/dev/null 2>&1; then echo "ERROR: el volumen $1 ya existe" >&2; exit 1; fi
  VOLUMES+=("$1")
  docker volume create --label scs.test=init-harness --label "scs.test.run=$RUN_ID" "$1" >/dev/null
}

failures=0
passed=0
run_case() { # caso [volumen] [acciones]
  local data_opt=(--tmpfs /var/lib/postgresql/data)
  [ -n "${2:-}" ] && data_opt=(-v "$2:/var/lib/postgresql/data")
  MSYS_NO_PATHCONV=1 docker run --rm --network none "${data_opt[@]}" \
    --label scs.test=init-harness --label "scs.test.run=$RUN_ID" \
    -e "SCS_HEALTHCHECK=$HEALTHCHECK" -e "SCS_ACTIONS=${3:-}" \
    -v "$(host_path "$PG_DIR/00-load-secrets.sh"):/src/00-load-secrets.sh:ro" \
    -v "$(host_path "$PG_DIR/01-init-databases.sql"):/src/01-init-databases.sql:ro" \
    -v "$(host_path "$PG_DIR/99-verify-and-clear.sh"):/src/99-verify-and-clear.sh:ro" \
    -v "$(host_path "$PG_DIR/scs-init-recovery.sh"):/src/scs-init-recovery.sh:ro" \
    -v "$(host_path "$HERE/init-harness.sh"):/src/init-harness.sh:ro" \
    --entrypoint bash "$IMAGE" /src/init-harness.sh "$1" 2>&1 | grep -E '^(RESULT |LOG: )' || true
}
expect() { # caso salida clave=valor...
  local name="$1" output="$2"; shift 2
  local ok=1 kv
  for kv in "$@"; do
    if ! grep -qxF "RESULT $kv" <<<"$output"; then ok=0; echo "  FALLO [$name]: se esperaba '$kv'"; fi
  done
  if [ "$ok" = 1 ]; then echo "OK    $name"; passed=$((passed + 1))
  else failures=$((failures + 1)); printf '%s\n' "$output" | sed 's/^/    /'; fi
}
expect_log() { # caso salida patrón
  if grep -qE "$3" <<<"$2"; then echo "OK    $1 (log: $3)"; passed=$((passed + 1))
  else failures=$((failures + 1)); echo "  FALLO [$1]: falta en el log '$3'"; printf '%s\n' "$2" | sed 's/^/    /'; fi
}
expect_no_log() { # caso salida patrón
  if grep -qE "$3" <<<"$2"; then failures=$((failures + 1)); echo "  FALLO [$1]: no debía aparecer '$3'"
  else echo "OK    $1 (sin: $3)"; passed=$((passed + 1)); fi
}

echo "== Primera inicialización =="
out="$(run_case ok)"
expect "inicialización correcta" "$out" entrypoint_exit=running server_running=yes server_uid=70 \
  server_password_vars=0 processes_with_secret_values=0 roles=10 databases=4 public_connect_dbs=0 \
  marker=yes health=ok
expect_log "inicialización correcta" "$out" 'SCS: inicialización verificada'

out="$(run_case missing)"
expect "secreto ausente" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "secreto ausente" "$out" 'secreto requerido ausente.*reports_db_migrator_password'
expect_no_log "secreto ausente (01 no se ejecutó)" "$out" 'running /docker-entrypoint-initdb.d/01-init-databases.sql'

out="$(run_case exec00)"
expect "00 ejecutable" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "00 ejecutable" "$out" '00-load-secrets.sh se ejecutó como programa'

out="$(run_case exec99)"
expect "99 ejecutable" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "99 ejecutable" "$out" 'falta 99-verify-and-clear.sh o es ejecutable'

out="$(run_case sqlmissing)"
expect "01 sin variables falla con código 3 (B2)" "$out" entrypoint_exit=3 server_running=no marker=no \
  sql_without_variables_exit=3 sql_reported_missing=1 roles_after_sql=0
expect_log "01 sin variables falla con código 3 (B2)" "$out" 'Required environment variable IDENTITY_DB_ADMIN_PASSWORD is missing'
expect_no_log "01 sin variables: 99 no llega a ejecutarse" "$out" 'SCS: inicialización verificada'

out="$(run_case fail_mid01)"
expect "01 interrumpido a mitad" "$out" entrypoint_exit=3 server_running=no pgdata_initialized=yes marker=no

out="$(run_case tamper_public)"
expect "B3: PUBLIC con CONNECT aborta" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "B3: PUBLIC con CONNECT aborta" "$out" 'PUBLIC conserva CONNECT en judicial_db'

out="$(run_case tamper_createdb)"
expect "B3: rol con CREATEDB aborta" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "B3: rol con CREATEDB aborta" "$out" 'rol con SUPERUSER o CREATEDB: identity_app'

out="$(run_case tamper_superuser)"
expect "B3: rol SUPERUSER aborta" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "B3: rol SUPERUSER aborta" "$out" 'rol con SUPERUSER o CREATEDB: judicial_app'

out="$(run_case tamper_schema)"
expect "B3: propietario del esquema reports aborta" "$out" entrypoint_failed=yes server_running=no marker=no
expect_log "B3: propietario del esquema reports aborta" "$out" 'esquema reports con propietario reports_admin'

echo "== B1: PGDATA incompleto persistente, reinicio y recuperación =="
vol="$RUN_ID-parcial"; new_volume "$vol"
out="$(run_case fail_mid01 "$vol")"
expect "P1 init interrumpida a mitad de 01" "$out" entrypoint_exit=3 pgdata_initialized=yes marker=no

out="$(run_case existing "$vol" sentinel_create)"
expect "P2 reinicio: el entrypoint omite init y el healthcheck lo detecta" "$out" server_running=yes \
  init_skipped=yes legacy_health_before=ok health=fail marker=no roles=10 databases=4 public_connect_dbs=4 sentinel=yes

out="$(run_case existing "$vol" recover_verificar)"
expect "P3 transición sobre PGDATA incompleto: no marca" "$out" recovery_verificar_exit=1 health=fail marker=no
expect_log "P3 transición sobre PGDATA incompleto: no marca" "$out" 'PUBLIC conserva CONNECT en identity_db'

out="$(run_case existing "$vol" recover_reparar)"
expect "P4 reparación sin borrar PGDATA: unhealthy antes, healthy después" "$out" health_before=fail \
  recovery_reparar_exit=0 health=ok marker=yes roles=10 databases=4 public_connect_dbs=0 sentinel=yes \
  server_password_vars=0 processes_with_secret_values=0

out="$(run_case existing "$vol")"
expect "P5 reinicio tras reparar: healthy y datos conservados" "$out" init_skipped=yes health_before=ok health=ok marker=yes sentinel=yes

out="$(run_case existing "$vol" recover_reparar)"
expect "P6 reparar sobre PGDATA verificado se rechaza" "$out" recovery_reparar_exit=2 health=ok marker=yes marker_unchanged=yes

# Regresión: "verificar" con la marca presente ejecutaba 99, que sobrescribe la marca (Permission denied
# con 0400 → código 1) o la ELIMINA si una verificación falla. Ahora se niega con 2 antes de comprobar nada.
out="$(run_case existing "$vol" recover_verificar)"
expect "P7 verificar con marca presente se rechaza (2) y no toca la marca" "$out" recovery_verificar_exit=2 \
  health=ok marker=yes marker_unchanged=yes
expect_log "P7 verificar con marca presente se rechaza (2) y no toca la marca" "$out" 'recovery-verificar: ERROR: PGDATA ya está verificado'
expect_no_log "P7 verificar con marca presente: 99 no se ejecuta" "$out" 'recovery-verificar: SCS: transición|Permission denied'

out="$(run_case existing "$vol" tamper_public_connect,recover_verificar,untamper_public_connect)"
expect "P8 verificar con marca y una comprobación que fallaría: 2, marca conservada" "$out" recovery_verificar_exit=2 \
  health=ok marker=yes marker_unchanged=yes public_connect_dbs=0
expect_no_log "P8 verificar con marca: no llega a comprobar ni borrar" "$out" 'PUBLIC conserva CONNECT|no se marca como verificada'

out="$(run_case existing "$vol" tamper_public_connect,recover_reparar,untamper_public_connect)"
expect "P9 reparar con marca y una comprobación que fallaría: 2, marca conservada" "$out" recovery_reparar_exit=2 \
  health=ok marker=yes marker_unchanged=yes public_connect_dbs=0
expect_no_log "P9 reparar con marca: no ejecuta 00/01/99" "$out" 'recovery-reparar: SCS: reparación|PUBLIC conserva CONNECT'

echo "== B1: transición de un volumen verificado anterior a la marca =="
vol2="$RUN_ID-transicion"; new_volume "$vol2"
out="$(run_case ok "$vol2")"
expect "T1 inicialización correcta en volumen" "$out" health=ok marker=yes
out="$(run_case existing "$vol2" strip_marker)"
expect "T2 volumen sin marca (anterior al cambio): unhealthy" "$out" init_skipped=yes health=fail marker=no
out="$(run_case existing "$vol2" recover_verificar)"
expect "T3 transición verificar: marca y healthy" "$out" recovery_verificar_exit=0 health=ok marker=yes roles=10

echo
echo "RESUMEN: $passed aprobadas, $failures fallida(s)"
if [ "$failures" -eq 0 ]; then echo "RESUMEN: todas las pruebas pasaron"; else exit 1; fi
