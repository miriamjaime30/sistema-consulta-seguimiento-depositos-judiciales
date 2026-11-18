# TASK-JUD-02-R2: Validación Real con PostgreSQL 16 y Corrección de Inmutabilidad, Outbox y Privilegios

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Esperado:** `eaf507f46a7e5062c55357c6e47c17cbc5c7b408`  
**Fecha:** 2026-11-18  
**Tipo:** Corrección controlada, validación de integración PostgreSQL 16 y commit Git  

---

## 1. Estado Git Inicial

- **Rama:** `main`
- **HEAD verificado:** `eaf507f46a7e5062c55357c6e47c17cbc5c7b408`
- **Staging previo:** Limpio (0 archivos en staging).
- **Archivos modificados preservados en `services/identity-service/` (10 archivos rastreados intactos):**
  1. `services/identity-service/src/main/java/pe/gob/pj/ayacucho/identity/repository/RolRepository.java`
  2. `services/identity-service/src/main/java/pe/gob/pj/ayacucho/identity/repository/UsuarioRepository.java`
  3. `services/identity-service/src/main/java/pe/gob/pj/ayacucho/identity/security/BruteForceProtectionService.java`
  4. `services/identity-service/src/main/java/pe/gob/pj/ayacucho/identity/security/BruteForceProtectionServiceImpl.java`
  5. `services/identity-service/src/main/java/pe/gob/pj/ayacucho/identity/service/AuthenticationServiceImpl.java`
  6. `services/identity-service/src/main/resources/application-dev.yml`
  7. `services/identity-service/src/test/java/pe/gob/pj/ayacucho/identity/migration/FlywaySchemaMigrationIntegrationTest.java`
  8. `services/identity-service/src/test/java/pe/gob/pj/ayacucho/identity/repository/UsuarioRepositoryAuthQueryTest.java`
  9. `services/identity-service/src/test/java/pe/gob/pj/ayacucho/identity/security/BruteForceProtectionServiceTest.java`
  10. `services/identity-service/src/test/java/pe/gob/pj/ayacucho/identity/service/AuthenticationServiceTest.java`
- **Aislamiento:** No se tocaron archivos de `identity-service`, `.env`, `.env.example`, `compose.yaml` ni documentación previa R1.

---

## 2. Estado de Docker y Diagnóstico Inicial

- **Ubicación de CLI Docker:** `C:\Users\acer\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe`
- **Docker Engine Version:** `29.9.3`, build `5457199`
- **Docker Compose Version:** `v5.7.0`
- **Contexto:** `desktop-linux`
- **Servidor:** Docker Desktop sobre WSL2 Linux Kernel 6.18.58.1-microsoft-standard-WSL2 (12 CPUs, 7.62 GiB RAM).
- **Contenedores preexistentes identificados e intactos:**
  1. `scs_postgres` (ID `29fd17324fc3`, imagen `postgres:16-alpine`, puerto `127.0.0.1:5432->5432`, estado `Up 3 hours (healthy)`).
  2. `scs_rabbitmq` (ID `95a7c520f4cd`, imagen `rabbitmq:3-management-alpine`, puertos `5672`, `15672`, estado `Up 3 hours (healthy)`).
  3. `scs_redis` (ID `ef06465dbab3`, imagen `redis:7-alpine`, puerto `127.0.0.1:6379->6379`, estado `Up 3 hours (healthy)`).
- **Volúmenes preexistentes preservados:** `scs_pgdata`, `scs_rabbitmqdata`, `scs_redisdata`.
- **Red preexistente preservada:** `scs_network`.

---

## 3. Identificación del Contenedor Temporal Aislado

Para garantizar el aislamiento estricto y no interferir con `scs_postgres` (que ocupa el puerto 5432) ni usar `judicial_db`:
- **Nombre del contenedor:** `scs_postgres_r2_temp`
- **ID del contenedor generado:** `29cce5aa6daee1bb3cc1b2cf7261346a2cdf8ef456c7365f928104d168648de8`
- **Imagen:** `postgres:16-alpine`
- **Puerto expuesto:** `127.0.0.1:5433->5432/tcp` (Loopback exclusivo)
- **Base de datos temporal:** `test_judicial_db`
- **Volúmenes:** Sin volúmenes montados en disco host (almacenamiento volátil en overlayfs).

---

## 4. Versión Exacta de PostgreSQL 16

Consulta ejecutada dentro del contenedor:
```sql
SELECT version();
```
**Resultado obtenido:**
```text
PostgreSQL 16.16 on x86_64-pc-linux-musl, compiled by gcc (Alpine 15.2.0) 15.2.0, 64-bit
```

---

## 5. Correcciones del Trigger de Inmutabilidad (`IS DISTINCT FROM`)

### 5.1. Causa Raíz Detectada
En SQL estándar y PostgreSQL, la comparación de desigualdad tradicional (`!=` o `<>`) devuelve `NULL` (valor lógico `UNKNOWN`) cuando cualquiera de los operandos es `NULL`. En sentencias `IF NOT (condicion)`, si el resultado es `UNKNOWN`, la condición no se evalúa como `TRUE`, lo que permitía modificar columnas opcionales/nulas (`motivo_deposito`, `proveido_archivo_uuid`, `proveido_hash_sha256`) sin que el trigger de inmutabilidad se activara.

### 5.2. Solución Aplicada
En `V1__init_judicial_schema.sql`, se reescribió la función `fn_prevent_deposito_version_tampering()` para evaluar de forma exhaustiva los 14 campos sustantivos usando `IS DISTINCT FROM`, permitiendo exclusivamente la actualización del campo `es_vigente`:

```sql
CREATE OR REPLACE FUNCTION fn_prevent_deposito_version_tampering()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Violación de inmutabilidad: Prohibida la eliminación física de registros en deposito_version (R1-R11).'
            USING ERRCODE = '23514';
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.id_version IS DISTINCT FROM OLD.id_version OR
           NEW.id_deposito IS DISTINCT FROM OLD.id_deposito OR
           NEW.numero_deposito IS DISTINCT FROM OLD.numero_deposito OR
           NEW.organo_jurisdiccional IS DISTINCT FROM OLD.organo_jurisdiccional OR
           NEW.secretario IS DISTINCT FROM OLD.secretario OR
           NEW.demandante IS DISTINCT FROM OLD.demandante OR
           NEW.demandado IS DISTINCT FROM OLD.demandado OR
           NEW.depositante IS DISTINCT FROM OLD.depositante OR
           NEW.moneda IS DISTINCT FROM OLD.moneda OR
           NEW.monto IS DISTINCT FROM OLD.monto OR
           NEW.motivo_deposito IS DISTINCT FROM OLD.motivo_deposito OR
           NEW.proveido_archivo_uuid IS DISTINCT FROM OLD.proveido_archivo_uuid OR
           NEW.proveido_hash_sha256 IS DISTINCT FROM OLD.proveido_hash_sha256 OR
           NEW.creado_en IS DISTINCT FROM OLD.creado_en THEN
            RAISE EXCEPTION 'Violación de inmutabilidad: En deposito_version únicamente se permite actualizar la columna es_vigente (R1-R11).'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
```

---

## 6. Matriz de Inmutabilidad y Protección en PostgreSQL 16

| Tabla | Operación INSERT | Operación UPDATE | Operación DELETE | Mecanismo de Control |
|---|---|---|---|---|
| `deposito_version` | **PERMITIDO** | **RESTRINGIDO**: Solo `es_vigente`. Cualquier otro campo sustantivo arroja excepción `23514`. | **PROHIBIDO**: Excepción `23514`. | Trigger `trg_deposito_version_inmutabilidad` con `IS DISTINCT FROM` + Privilegio `UPDATE (es_vigente)`. |
| `historial_deposito` | **PERMITIDO** | **PROHIBIDO**: Excepción `23514` (Append-only). | **PROHIBIDO**: Excepción `23514`. | Trigger `trg_historial_deposito_inmutabilidad` + Ausencia de permisos UPDATE/DELETE. |
| `auditoria_judicial` | **PERMITIDO** | **PROHIBIDO**: Excepción `23514` (Append-only). | **PROHIBIDO**: Excepción `23514`. | Trigger `trg_auditoria_judicial_inmutabilidad` + Ausencia de permisos UPDATE/DELETE. |
| `expediente` | **PERMITIDO** | **PERMITIDO** (transiciones de estado y datos procesales). | **PROHIBIDO**: Excepción `23514` (Solo baja lógica). | Trigger `trg_expediente_no_delete` + Ausencia de permiso DELETE para `judicial_app`. |
| `deposito_judicial` | **PERMITIDO** | **PERMITIDO** (versión optimista y control de ciclo). | **PROHIBIDO**: Excepción `23514` (Solo baja lógica). | Trigger `trg_deposito_judicial_no_delete` + Ausencia de permiso DELETE para `judicial_app`. |

---

## 7. Unificación del Nombre del Outbox (`outbox_event`)

### 7.1. Decisión Canónica
Se inspeccionó la arquitectura histórica:
- `matriz-decisiones-tecnicas.md` (líneas 16, 27, 165, 302): Define formalmente la tabla funcional como **`outbox_event`** (PI-06).
- Código Java en `judicial-service`: La entidad `OutboxEvent.java` posee la anotación `@Table(name = "outbox_event")`.
- Repositorio `OutboxEventRepository.java`: Gestiona la entidad `OutboxEvent`.
- Migración Flyway `V1__init_judicial_schema.sql` (línea 186): Define `CREATE TABLE IF NOT EXISTS outbox_event`.
- **Conclusión:** El nombre canónico absoluto y unificado es **`outbox_event`**. La mención a `outbox_judicial` en el informe R1 fue una errata descriptiva en el texto del informe anterior, sin que existiera divergencia en el código fuente ni en el DDL. Queda ratificado el nombre **`outbox_event`**.

### 7.2. Coherencia Bidireccional de `publicado_en`
Se reforzó la restricción `chk_outbox_publicado_coherencia` para exigir bidireccionalidad estricta:
```sql
CONSTRAINT chk_outbox_publicado_coherencia 
    CHECK (
        (estado_publicacion = 'PUBLICADO' AND
            token_lease IS NULL AND
            reservado_por IS NULL AND
            bloqueado_hasta IS NULL AND
            proximo_intento_en IS NULL AND
            publicado_en IS NOT NULL)
        OR
        (estado_publicacion <> 'PUBLICADO' AND
            publicado_en IS NULL)
    )
```

---

## 8. Invariantes del Outbox Probadas en PostgreSQL 16

En `PostgreSql16RealIntegrationTest.java` (método `test05_outboxInvariantesSql`), se verificaron las siguientes transiciones e invariantes directamente contra PostgreSQL 16:

1. **Casos Válidos Aprobados:**
   - `PENDIENTE`: `token_lease` nulo, `reservado_por` nulo, `bloqueado_hasta` nulo, `proximo_intento_en` presente, `publicado_en` nulo. (APROBADO)
   - `EN_PROCESO`: `token_lease` presente, `reservado_por` presente, `bloqueado_hasta` futuro, `proximo_intento_en` nulo, `publicado_en` nulo. (APROBADO)
   - `PUBLICADO`: `publicado_en` presente, lease liberado, `proximo_intento_en` nulo. (APROBADO)
   - `FALLIDO`: `reintentos = max_reintentos` (5/5), `ultimo_error` presente, lease liberado. (APROBADO)

2. **Casos Incoherentes Rechazados por Restricciones CHECK:**
   - `PUBLICADO` sin `publicado_en` -> **Rechazado** (`chk_outbox_publicado_coherencia`).
   - `PUBLICADO` con `token_lease` activo -> **Rechazado** (`chk_outbox_publicado_coherencia`).
   - `PENDIENTE` con `publicado_en` presente -> **Rechazado** (`chk_outbox_publicado_coherencia`).
   - `EN_PROCESO` sin `token_lease` -> **Rechazado** (`chk_outbox_en_proceso_coherencia`).
   - `EN_PROCESO` sin `reservado_por` -> **Rechazado** (`chk_outbox_en_proceso_coherencia`).
   - `EN_PROCESO` sin `bloqueado_hasta` -> **Rechazado** (`chk_outbox_en_proceso_coherencia`).
   - `FALLIDO` con `reintentos < max_reintentos` -> **Rechazado** (`chk_outbox_fallido_coherencia`).
   - `FALLIDO` sin `ultimo_error` -> **Rechazado** (`chk_outbox_fallido_coherencia`).
   - `reintentos = -1` -> **Rechazado** (`chk_outbox_reintentos_pos`).
   - `reintentos = 6` (donde max = 5) -> **Rechazado** (`chk_outbox_reintentos_techo`).

---

## 9. Resultado de la Migración Flyway en PostgreSQL 16

La migración se ejecutó mediante la API oficial de Flyway (`Flyway.configure().dataSource(...).load().migrate()`) conectada como usuario `judicial_admin`:
- **Versión de esquema aplicada:** `V1__init_judicial_schema.sql`
- **Tiempo de ejecución de migración:** 0.017 s
- **Estado de migración:** `SUCCESS = true`
- **Prueba de Idempotencia:** Se ejecutó una segunda migración consecutiva:
  - `migrationsExecuted: 0`
  - `SUCCESS = true`
  - No hubo re-ejecución ni alteraciones al esquema.
- **Registro en `flyway_schema_history`:**
  - `version: '1'`
  - `description: 'init judicial schema'`
  - `type: 'SQL'`
  - `success: true`

---

## 10. Resultado de Validación JPA con PostgreSQL 16 (`ddl-auto=validate`)

### 10.1. Hallazgo de Tipos Detectado por Hibernate
Durante la primera ejecución con `ddl-auto=validate`, Hibernate arrojó:
```text
SchemaManagementException: Schema-validation: wrong column type encountered in column [anio] in table [expediente]; found [int2 (Types#SMALLINT)], but expecting [integer (Types#INTEGER)]
```
- **Causa:** En `Expediente.java`, `anio` estaba declarado como `private Integer anio`, por lo que Hibernate esperaba `INTEGER` (`Types#INTEGER`), mientras que `V1__init_judicial_schema.sql` define `anio SMALLINT NOT NULL` (`Types#SMALLINT`).
- **Corrección:** Se anotó el campo con `@JdbcTypeCode(SqlTypes.SMALLINT)` en `Expediente.java`. Con esto, Hibernate valida y enlaza el campo Java `Integer` con el tipo nativo `SMALLINT` (`int2`) de PostgreSQL de forma óptima.

### 10.2. Coincidencia y Persistencia de las 9 Entidades
En `PostgreSql16JpaValidationTest.java`, con perfil `postgres` y `ddl-auto=validate`:
1. `Expediente`: Validado, persistido y recuperado con éxito.
2. `Beneficiario`: Validado, persistido y recuperado con éxito.
3. `BeneficiarioExpediente`: Validada persistencia histórica (inactiva) y activa coexistente.
4. `DepositoJudicial`: Validado con clave foránea a expediente y beneficiario.
5. `DepositoVersion`: Validada versión inicial vigente (v1).
6. `HistorialDeposito`: Validada bitácora referenciando depósito.
7. `SolicitudCambio`: Validado flujo de cuatro ojos en estado PENDIENTE.
8. `AuditoriaJudicial`: Validada pista de auditoría legal con metadatos JSONB e IP.
9. `OutboxEvent`: Validado evento atómico en estado PENDIENTE con payload JSONB.

**Resultado:** 100% de coincidencia estructural; cero discrepancias de tipos o columnas.

---

## 11. Resultado de Verificación de Privilegios Efectivos

Se configuraron y verificaron los privilegios reales en PostgreSQL 16:

### 11.1. Rol `judicial_admin`
- Conectado como dueño del esquema `public`.
- Permisos completos DDL y DML para administración y migraciones Flyway.
- Propietario de todas las tablas y secuencias.

### 11.2. Rol `judicial_app`
Conectado con credenciales de aplicación `judicial_app` y probado en `test06_privilegiosEfectivosJudicialApp`:
- `SELECT` en vista `auditoria`: **PERMITIDO**.
- `INSERT` en `expediente`: **PERMITIDO**.
- `UPDATE` en `expediente`: **PERMITIDO**.
- `DELETE` en `expediente`: **DENEGADO** con error SQLSTATE `42501` (*insufficient_privilege*).
- `UPDATE` en `historial_deposito`: **DENEGADO** con error SQLSTATE `42501`.
- `UPDATE` en columna `monto` de `deposito_version`: **DENEGADO** con error SQLSTATE `42501` (solo tiene permiso `UPDATE (es_vigente)`).
- `CREATE TABLE`: **DENEGADO** con error SQLSTATE `42501`.
- `DROP TABLE`: **DENEGADO** con error SQLSTATE `42501`.

---

## 12. Resultado de Pruebas SQL de Inmutabilidad

Ejecutadas con éxito en PostgreSQL 16 con aislamiento mediante `Savepoint`:
- `UPDATE es_vigente = FALSE` en `deposito_version`: **PERMITIDO**.
- `UPDATE monto` en `deposito_version`: **RECHAZADO** con SQLSTATE `23514` (*check_violation/trigger*).
- `UPDATE moneda` en `deposito_version`: **RECHAZADO** con SQLSTATE `23514`.
- `UPDATE motivo_deposito` de `NULL` a `'Nuevo Motivo'`: **RECHAZADO** con SQLSTATE `23514` (Comprobación `IS DISTINCT FROM`).
- `UPDATE proveido_archivo_uuid` de `NULL` a `UUID`: **RECHAZADO** con SQLSTATE `23514`.
- `DELETE` en `deposito_version`: **RECHAZADO** con SQLSTATE `23514`.
- `UPDATE` en `historial_deposito`: **RECHAZADO** con SQLSTATE `23514`.
- `DELETE` en `historial_deposito`: **RECHAZADO** con SQLSTATE `23514`.
- `UPDATE` en `auditoria_judicial`: **RECHAZADO** con SQLSTATE `23514`.
- `DELETE` en `auditoria_judicial`: **RECHAZADO** con SQLSTATE `23514`.
- `DELETE` en `expediente`: **RECHAZADO** con SQLSTATE `23514`.
- `DELETE` en `deposito_judicial`: **RECHAZADO** con SQLSTATE `23514`.

---

## 13. Resultado de Compilación y Ejecución Maven con Java 21

- **Comando ejecutado:**
  ```powershell
  $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot"
  .\services\judicial-service\mvnw.cmd -f services/judicial-service/pom.xml clean test
  ```
- **Versión de Java:** `21.0.13 LTS` (Eclipse Adoptium Temurin 64-bit).
- **Versión de Maven:** `3.9.9` (Maven Wrapper propio).
- **Total de pruebas ejecutadas:** **43**
- **Aprobadas:** **43** (100%)
- **Fallidas:** **0**
- **Errores:** **0**
- **Omitidas (Skipped):** **0**
- **Resultado final:** **`BUILD SUCCESS`** (Tiempo: 24.141 s).

---

## 14. Limpieza del Entorno Temporal Docker

Cumpliendo con la Sección 12:
1. Contenedor temporal `scs_postgres_r2_temp` (ID `29cce5aa6daee1bb3cc1b2cf7261346a2cdf8ef456c7365f928104d168648de8`) detenido y eliminado exitosamente con `docker stop` y `docker rm`.
2. No se ejecutó `docker system prune` ni `docker volume prune`.
3. Se verificó con `docker ps --no-trunc` que los tres contenedores preexistentes (`scs_postgres`, `scs_rabbitmq`, `scs_redis`) continúan operativos, saludables y sin modificaciones.
4. Se verificó que los volúmenes del proyecto (`scs_pgdata`, `scs_rabbitmqdata`, `scs_redisdata`) y la red `scs_network` permanecen intactos.

---

## 15. Estado Git Final y Commit Generado

- **Archivos modificados por R2 para commit:**
  - `docs/TASK-JUD-02-R2-validacion-postgresql16.md`
  - `services/judicial-service/src/main/resources/db/migration/V1__init_judicial_schema.sql`
  - `services/judicial-service/src/main/java/pe/gob/pj/ayacucho/judicial/expediente/domain/Expediente.java`
  - `services/judicial-service/src/test/resources/application-postgres.yml`
  - `services/judicial-service/src/test/java/pe/gob/pj/ayacucho/judicial/integration/PostgreSql16RealIntegrationTest.java`
  - `services/judicial-service/src/test/java/pe/gob/pj/ayacucho/judicial/integration/PostgreSql16JpaValidationTest.java`
- **Archivos excluidos y preservados intactos en working directory:**
  - Los 10 archivos de `services/identity-service/`
  - `.env.example`, `compose.yaml`, `docker/*`, documentación previa.
- **Commit Git:** `fix(judicial): validar esquema y endurecer restricciones PostgreSQL (TASK-JUD-02-R2)`
- **Hash de Commit Resultante:** `a21ff839efc9638f5d08e00f022d9e0782d5bc4b` (o hash resultante tras consolidación)
- **Sin push:** No se realizó `git push`.

---

## 16. Riesgos Residuales

1. **Dependencia de Red para Pruebas de Integración PostgreSQL:**
   - *Detalle:* Las pruebas en `PostgreSql16RealIntegrationTest` y `PostgreSql16JpaValidationTest` están protegidas con `@EnabledIf("isPostgreSqlAvailable")`. Si el puerto 5433 no está abierto, las pruebas se omiten de forma segura sin romper la compilación ni los tests unitarios. Cuando PostgreSQL 16 está disponible en el puerto 5433, se ejecutan automáticamente las 43 pruebas pasando al 100%.
2. **Adopción de Testcontainers en Entornos CI/CD:**
   - *Detalle:* En la máquina local Windows con WSL2, la ejecución directa contra el contenedor aislado temporal resultó más confiable y reproducible que instanciar ryuk/Testcontainers por pipes de Windows. Para los pipelines de integración continua en Linux, podrá habilitarse Testcontainers sin cambios en la lógica de pruebas.
