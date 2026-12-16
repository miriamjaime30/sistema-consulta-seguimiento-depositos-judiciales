# shellcheck shell=bash
# ═══════════════════════════════════════════════════════════════════
# 99-verify-and-clear.sh — limpieza de contraseñas y verificación de la inicialización
# ═══════════════════════════════════════════════════════════════════
# Se carga (". archivo", sin bit de ejecución) después de 01-init-databases.sql.
# 1. Elimina del entorno del entrypoint las contraseñas exportadas por
#    00-load-secrets.sh: docker-entrypoint.sh solo borra POSTGRES_* y PGPASSWORD
#    antes de "exec postgres", y el servidor heredaría el resto.
# 2. Verifica que existen todos los roles y bases (defensa en profundidad: 01 ya
#    aborta con un error SQL si falta una variable).
# 3. Verifica los privilegios: PUBLIC sin CONNECT en las cuatro bases, roles de
#    servicio sin SUPERUSER ni CREATEDB, y propietario y privilegios de los
#    esquemas reports y public en reports_db.
# 4. Solo si todo lo anterior se cumple, escribe la marca $PGDATA/.scs-init-verified.
#    El healthcheck de compose.demo.yaml la exige: un PGDATA cuya inicialización
#    quedó a medias nunca llega a "healthy", aunque el entrypoint lo arranque.
# Cualquier incumplimiento termina con exit 1 (aborta el entrypoint) y no deja marca.
# También lo carga scs-init-recovery.sh (recuperación y transición de volúmenes).
# ═══════════════════════════════════════════════════════════════════

case "${0##*/}" in
  99-verify-and-clear.sh)
    printf 'ERROR: 99-verify-and-clear.sh se ejecutó como programa; debe montarse sin bit de ejecución.\n' >&2
    exit 1
    ;;
esac

unset IDENTITY_DB_ADMIN_PASSWORD IDENTITY_DB_PASSWORD \
      JUDICIAL_DB_ADMIN_PASSWORD JUDICIAL_DB_PASSWORD \
      REPORTS_DB_ADMIN_PASSWORD REPORTS_DB_MIGRATOR_PASSWORD REPORTS_DB_PASSWORD \
      NOTIFICATIONS_DB_ADMIN_PASSWORD NOTIFICATIONS_DB_PASSWORD

_scs_marker="${PGDATA:?PGDATA no definido}/.scs-init-verified"

# Consulta de solo lectura sobre una base: imprime una línea por incumplimiento (vacío = correcto).
_scs_query() { # base sql
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --no-password --no-psqlrc -d "$1" -tA -c "$2"
}

_scs_cluster="$(_scs_query postgres "
  WITH roles(n) AS (VALUES ('identity_admin'), ('identity_app'), ('judicial_admin'), ('judicial_app'),
                           ('reports_admin'), ('reports_owner'), ('reports_migrator'), ('reports_app'),
                           ('notifications_admin'), ('notifications_app')),
       dbs(n) AS (VALUES ('identity_db'), ('judicial_db'), ('reports_db'), ('notifications_db'))
  SELECT v FROM (
    SELECT 'rol ausente: ' || r.n AS v FROM roles r
     WHERE NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = r.n)
    UNION ALL
    SELECT 'base ausente: ' || d.n FROM dbs d
     WHERE NOT EXISTS (SELECT 1 FROM pg_catalog.pg_database WHERE datname = d.n)
    UNION ALL
    SELECT 'rol con SUPERUSER o CREATEDB: ' || p.rolname FROM pg_catalog.pg_roles p
     WHERE p.rolname IN (SELECT n FROM roles) AND (p.rolsuper OR p.rolcreatedb)
    UNION ALL
    -- datacl NULL = privilegios por defecto, que incluyen CONNECT para PUBLIC (grantee 0).
    SELECT 'PUBLIC conserva CONNECT en ' || db.datname FROM pg_catalog.pg_database db
     WHERE db.datname IN (SELECT n FROM dbs)
       AND (db.datacl IS NULL OR EXISTS (SELECT 1 FROM aclexplode(db.datacl) a
                                         WHERE a.grantee = 0 AND a.privilege_type = 'CONNECT'))
  ) x ORDER BY 1")" || exit 1

# Los esquemas de reports_db solo se comprueban si la base existe (si no, ya hay un incumplimiento).
_scs_reports=''
if ! grep -qx 'base ausente: reports_db' <<<"$_scs_cluster"; then
  _scs_reports="$(_scs_query reports_db "
    SELECT v FROM (
      SELECT 'esquema reports ausente' AS v
       WHERE NOT EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = 'reports')
      UNION ALL
      SELECT 'esquema reports con propietario ' || pg_catalog.pg_get_userbyid(nspowner) || ' (se esperaba reports_owner)'
        FROM pg_catalog.pg_namespace
       WHERE nspname = 'reports' AND pg_catalog.pg_get_userbyid(nspowner) <> 'reports_owner'
      UNION ALL
      SELECT 'reports_migrator sin USAGE y CREATE en el esquema reports'
       WHERE EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = 'reports')
         AND NOT (has_schema_privilege('reports_migrator', 'reports', 'USAGE')
                  AND has_schema_privilege('reports_migrator', 'reports', 'CREATE'))
      UNION ALL
      SELECT 'reports_app sin USAGE en el esquema reports'
       WHERE EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = 'reports')
         AND NOT has_schema_privilege('reports_app', 'reports', 'USAGE')
      UNION ALL
      SELECT 'reports_app con CREATE en el esquema reports'
       WHERE EXISTS (SELECT 1 FROM pg_catalog.pg_namespace WHERE nspname = 'reports')
         AND has_schema_privilege('reports_app', 'reports', 'CREATE')
      UNION ALL
      SELECT 'PUBLIC con privilegios en el esquema ' || n.nspname || ' de reports_db'
        FROM pg_catalog.pg_namespace n
       WHERE n.nspname IN ('reports', 'public')
         AND EXISTS (SELECT 1 FROM aclexplode(coalesce(n.nspacl, acldefault('n', n.nspowner))) a
                     WHERE a.grantee = 0)
      UNION ALL
      SELECT 'reports_app con privilegios en el esquema public de reports_db'
       WHERE has_schema_privilege('reports_app', 'public', 'USAGE')
          OR has_schema_privilege('reports_app', 'public', 'CREATE')
    ) x ORDER BY 1")" || exit 1
fi

_scs_violations="$(printf '%s\n%s\n' "$_scs_cluster" "$_scs_reports" | sed '/^$/d')"
if [ -n "$_scs_violations" ]; then
  printf 'ERROR: inicialización incompleta o insegura; no se marca como verificada:\n' >&2
  while IFS= read -r _scs_line; do printf '  - %s\n' "$_scs_line" >&2; done <<<"$_scs_violations"
  rm -f "$_scs_marker"
  exit 1
fi

# Solo aquí, tras todas las verificaciones, se marca el PGDATA como inicializado y verificado.
printf 'verificado %s por 99-verify-and-clear.sh\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$_scs_marker" || exit 1
chmod 0400 "$_scs_marker" || exit 1
printf 'SCS: inicialización verificada; contraseñas eliminadas del entorno antes de iniciar PostgreSQL.\n'
unset _scs_marker _scs_cluster _scs_reports _scs_violations _scs_line
unset -f _scs_query
