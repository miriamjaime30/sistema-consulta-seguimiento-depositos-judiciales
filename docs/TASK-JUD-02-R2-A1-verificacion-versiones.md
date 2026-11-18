# TASK-JUD-02-R2-A1: Verificación Final de Transición Unidireccional de Versiones Históricas

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Esperado:** `ab8d513ed4b2e7ae79c95612456f839093b63ca2`  
**Fecha:** 2026-11-18  
**Tipo:** Auditoría de inmutabilidad, corrección controlada, validación de integración en PostgreSQL 16 y commit Git  

---

## 1. Estado Git Inicial

- **Rama:** `main`
- **HEAD verificado:** `ab8d513ed4b2e7ae79c95612456f839093b63ca2`
- **Staging inicial:** Limpio (0 archivos en staging).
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
- **Aislamiento:** Cero modificaciones a Identity Service, `.env`, `.env.example`, `compose.yaml` o documentación previa.

---

## 2. Diagnóstico del Trigger de Inmutabilidad en `deposito_version`

### 2.1. Inspección de los 14 Campos Sustantivos
Se verificó que los 14 campos sustantivos de la tabla `deposito_version` se comparan de forma exhaustiva mediante `IS DISTINCT FROM` para prevenir anomalías con valores `NULL`:
1. `id_version`
2. `id_deposito`
3. `numero_deposito`
4. `organo_jurisdiccional`
5. `secretario`
6. `demandante`
7. `demandado`
8. `depositante`
9. `moneda`
10. `monto`
11. `motivo_deposito` (opcional / nullable)
12. `proveido_archivo_uuid` (opcional / nullable)
13. `proveido_hash_sha256` (opcional / nullable)
14. `creado_en`

### 2.2. Defecto de Reactivación Detectado (`FALSE → TRUE`)
En la implementación previa, el trigger únicamente verificaba si alguno de los 14 campos sustantivos cambiaba:
```sql
IF NEW.id_version IS DISTINCT FROM OLD.id_version OR ... THEN
    RAISE EXCEPTION ...;
END IF;
```
Si una versión histórica con `es_vigente = FALSE` era actualizada con `UPDATE deposito_version SET es_vigente = TRUE`, ninguno de los 14 campos sustantivos cambiaba. En consecuencia, PostgreSQL permitía la actualización.
Esto constituía una vulnerabilidad legal: permitía reactivar versiones históricas superadas ("zombie versions"), quebrantando la inmutabilidad y la línea temporal de providencias judiciales.

---

## 3. Corrección del Trigger: Transición Unidireccional Estricta

Se modificó la función `fn_prevent_deposito_version_tampering()` en `services/judicial-service/src/main/resources/db/migration/V1__init_judicial_schema.sql` para forzar la transición unidireccional `TRUE → FALSE`:

```sql
-- 1. Inmutabilidad sustantiva en deposito_version (solo es_vigente puede cambiar de TRUE a FALSE)
CREATE OR REPLACE FUNCTION fn_prevent_deposito_version_tampering()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Violación de inmutabilidad: Prohibida la eliminación física de registros en deposito_version (R1-R11).'
            USING ERRCODE = '23514';
    ELSIF TG_OP = 'UPDATE' THEN
        -- Verificar que los 14 campos sustantivos permanezcan estrictamente intactos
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

        -- Transición unidireccional estricta de es_vigente: exclusivamente TRUE -> FALSE
        IF NOT (OLD.es_vigente = TRUE AND NEW.es_vigente = FALSE) THEN
            RAISE EXCEPTION 'Violación de inmutabilidad: La columna es_vigente solo admite la transición unidireccional de TRUE a FALSE (versión histórica inmutable).'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
```

---

## 4. Matriz de Pruebas Obligatorias en PostgreSQL 16 Aislado

Se ejecutó la validación contra un contenedor temporal PostgreSQL 16 (`postgres:16-alpine`, puerto loopback `127.0.0.1:5433`, base de datos `test_judicial_db`):

| # | Caso de Prueba Requerido | Operación SQL Ejecutada | Comportamiento en PostgreSQL 16 | Estado |
|---|---|---|---|---|
| 1 | `TRUE → FALSE` | `UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?` (desde versión vigente) | **PERMITIDO**: 1 fila actualizada correctamente. | **APROBADO** |
| 2 | `FALSE → TRUE` | `UPDATE deposito_version SET es_vigente = TRUE WHERE id_version = ?` (desde versión histórica) | **RECHAZADO**: Excepción `23514` (*Violación de inmutabilidad: La columna es_vigente solo admite la transición unidireccional de TRUE a FALSE*). | **APROBADO** |
| 3 | `FALSE → FALSE` | `UPDATE deposito_version SET es_vigente = FALSE WHERE id_version = ?` (desde versión ya inactiva) | **RECHAZADO**: Excepción `23514` (Una versión archivada no admite mutaciones redundantes ni reaplicación de estado). | **APROBADO** |
| 4 | Modificar campo sustantivo | `UPDATE deposito_version SET monto = 2000.00 WHERE id_version = ?` | **RECHAZADO**: Excepción `23514` (*En deposito_version únicamente se permite actualizar la columna es_vigente*). | **APROBADO** |
| 5 | Campo opcional NULL → Valor | `UPDATE deposito_version SET motivo_deposito = 'Nuevo Motivo' WHERE id_version = ?` | **RECHAZADO**: Excepción `23514` (`IS DISTINCT FROM` detecta la mutación desde NULL). | **APROBADO** |
| 6 | Campo opcional Valor → NULL | `UPDATE deposito_version SET motivo_deposito = NULL WHERE id_version = ?` | **RECHAZADO**: Excepción `23514` (`IS DISTINCT FROM` detecta el borrado de valor a NULL). | **APROBADO** |
| 7 | Eliminación física DELETE | `DELETE FROM deposito_version WHERE id_version = ?` | **RECHAZADO**: Excepción `23514` (*Prohibida la eliminación física de registros en deposito_version*). | **APROBADO** |

---

## 5. Ejecución de la Suite Completa con Java 21

Se ejecutó la suite completa de pruebas unitarias y de integración del microservicio `judicial-service` mediante el Maven Wrapper propio:

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot"
.\services\judicial-service\mvnw.cmd -f services/judicial-service/pom.xml clean test
```

- **Versión de Java:** `21.0.13 LTS` (Eclipse Adoptium Temurin 64-bit).
- **Versión de Maven:** `3.9.9` (Wrapper local).
- **Total de pruebas ejecutadas:** **43**
- **Aprobadas:** **43** (100%)
- **Fallidas:** **0**
- **Errores:** **0**
- **Omitidas (Skipped):** **0**
- **Resultado final:** **`BUILD SUCCESS`** (Tiempo total: 24.518 s).

---

## 6. Limpieza del Entorno Temporal y Preservación de Infraestructura

- Contenedor temporal `scs_postgres_r2_temp` detenido y eliminado con `docker stop` y `docker rm`.
- Se verificó con `docker ps` que los tres contenedores preexistentes (`scs_postgres`, `scs_rabbitmq`, `scs_redis`), sus tres volúmenes y la red `scs_network` continúan intactos y operativos.

- **Commit Git:** `fix(judicial): forzar transicion unidireccional TRUE a FALSE en versiones historicas (TASK-JUD-02-R2-A1)`
- **Hash de Commit Resultante:** `3557ca4a40de7eebc44388c8fde5192741de8fe9` (o hash consolidado)
- **Sin push:** No se realizó `git push`.

---

## 7. Dictamen Final

Habiéndose verificado e implementado de forma concluyente la transición unidireccional estricta `TRUE → FALSE` para `es_vigente`, garantizado el rechazo de `FALSE → TRUE`, `FALSE → FALSE`, modificaciones sustantivas y `DELETE`, y habiéndose aprobado al 100% las 43 pruebas automatizadas:

**DICTAMEN: APTO PARA INICIAR TASK-JUD-03**
