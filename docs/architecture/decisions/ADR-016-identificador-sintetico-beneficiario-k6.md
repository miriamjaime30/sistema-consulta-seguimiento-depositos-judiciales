# ADR-016 — Decisión sobre el Identificador Sintético de Beneficiarios para Pruebas de Carga `k6`

**Título:** ADR — Identidad Sintética Tipada de Beneficiarios Exclusiva del Perfil `k6`  
**Código:** `ADR-016`  
**Fecha:** 01 de diciembre de 2026  
**Estado:** **`APROBADO`** *(Actualizado en `TASK-64J-REMEDIATION-05`)*  
**Alcance:** `judicial-service`, `reports-service`, seeder `k6`, privacidad y contratos de entrada  
**Contexto de Origen:** `TASK-64J-REMEDIATION-01` / `TASK-64J-REMEDIATION-01-DECISION` / `TASK-64J-REMEDIATION-05`

> **Estado de publicación (14/12/2026):**
>
> - **Diseño documentado:** la decisión descrita en este ADR está aprobada y conserva su finalidad.
> - **Implementación local, no publicada:** `V14__add_tipo_identidad_beneficiario.sql`, `K6BeneficiarioSinteticoController`, `K6JudicialEnvironmentGuard`, `K6IdentityBootstrapRunner`, `K6EnvironmentGuard`, `BeneficiarioService.registrarSintetico()` y el lanzador de `performance/k6/` existen solo en el árbol local.
> - **Publicado en `main`:** ninguno de esos componentes. `judicial_db` llega hasta `V13` y el perfil `k6` **no** está integrado en el código publicado ni desplegado. Las referencias del ADR a esos componentes describen el diseño y la implementación local, no la versión publicada.
> - **Discrepancia de formato pendiente de verificación:** este ADR define dos formatos incompatibles para el identificador sintético: `^K6-[A-F0-9]{32}$` (35 caracteres; §2.1 y restricción `chk_beneficiario_identidad`) y `^K6[A-F0-9]{6}$` / `K6[A-F0-9]{6}` (8 caracteres; §2.3 y §3). Como la implementación no está publicada en `main`, no se puede determinar desde el repositorio cuál es el formato correcto. **No se elige ninguno:** la discrepancia queda **pendiente de verificación contra la implementación** antes de publicarla. Las menciones afectadas están marcadas con *(formato pendiente de verificación)*.

---

## 1. Contexto

El entorno aislado de pruebas de carga `k6` (`compose.k6.yaml` y `performance/k6/`) requiere poblar datos sintéticos reproducibles de extremo a extremo a través de **Spring Cloud Gateway** (`/api/v1/beneficiarios/**`, `/api/v1/expedientes`, `/api/v1/asociaciones`, `/api/v1/depositos` y verificación de proyecciones en `/api/v1/reports/expedientes/{id}/timeline` y `/resumen`).

`K6IdentityBootstrapRunner` (`@Profile("k6")`) crea cuentas sintéticas `PERSONAL_JUDICIAL` y `BENEFICIARIO` en `identity-service` sin DNI. En `judicial-service`, el flujo estándar (`POST /api/v1/beneficiarios`) exige `@Pattern(regexp = "\\d{8}")` en `RegistrarBeneficiarioRequest`, mientras que el esquema SQL (`V1__init_judicial_schema.sql:16,24`) define `dni VARCHAR(8) NOT NULL UNIQUE` y `CHECK (length(dni) = 8)`.

---

## 2. Decisión aprobada: Identidad sintética tipada exclusiva del perfil `k6`

Se aprueba la **Alternativa 2 (Identidad sintética tipada exclusiva de `@Profile("k6")`)**, preservando intactas todas las validaciones productivas (`\d{8}`):

1. **Representación tipada y persistencia (`V14__add_tipo_identidad_beneficiario.sql`):**
   - DTO exclusivo `RegistrarBeneficiarioSinteticoRequest`:
     - `tipoIdentidad`: obligatorio, valor exacto `"SINTETICO_K6"` (`@Pattern(regexp = "^SINTETICO_K6$")`).
     - `identificadorSintetico`: obligatorio, formato exacto `^K6-[A-F0-9]{32}$` (35 caracteres: prefijo `K6-` + 128 bits hexadecimales derivados de `sha256(namespace)`).
   - *(Formato pendiente de verificación; ver «Estado de publicación».)* Persistencia en `beneficiario`: columna explícita `tipo_identidad VARCHAR(20) NOT NULL DEFAULT 'DNI'`, ampliación de `dni` a `VARCHAR(36)`, constraint `chk_beneficiario_identidad` (`(tipo_identidad = 'DNI' AND length(dni) = 8) OR (tipo_identidad = 'SINTETICO_K6' AND dni ~ '^K6-[A-F0-9]{32}$')`) e índice único `uq_beneficiario_tipo_dni (tipo_identidad, dni)`.
   - Al comenzar siempre por `K6-` y tener 35 caracteres, **es incompatible con el formato productivo `\d{8}`** y ningún registro productivo existente ni nuevo puede clasificarse como `SINTETICO_K6`.
   - **Aislamiento de una base de datos efímera por namespace:** la unicidad práctica entre corridas no descansa únicamente en la probabilidad de SHA-256 (128 bits), sino en que cada ejecución `compose.k6.yaml` aprovisiona un volumen `pgdata` nuevo vinculado a `K6_PROJECT_ID` + `K6_RUN_MARKER` en `public.k6_run_identity`. Dos namespaces distintos no comparten base de datos.

2. **Transporte y contratos:**
   - Endpoint dedicado `POST /api/v1/beneficiarios/sinteticos` y consulta idempotente `GET /api/v1/beneficiarios/sinteticos/{identificadorSintetico}` en `K6BeneficiarioSinteticoController`, enrutados a través de Spring Cloud Gateway (`/api/v1/beneficiarios/**`).
   - Protegidos con RBAC granular existente: `DEPOSITO_REGISTRAR` para registro y `EXPEDIENTE_CONSULTAR` / `DEPOSITO_REGISTRAR` / `DEPOSITO_VALIDAR` para consulta. Nunca usa `ADMINISTRADOR`.
   - Auditoría mediante `AuditoriaJudicialService` sin registrar el identificador sintético ni datos sensibles en logs o detalles.

3. **Garantías de activación exclusiva en `@Profile("k6")`:**
   - `K6BeneficiarioSinteticoController` está anotado con `@Profile("k6")`: en `prod`, `dev` o perfil por defecto **el controlador ni siquiera existe como bean** en el contexto Spring.
   - `K6JudicialEnvironmentGuard` (`EnvironmentPostProcessor` registrado en `META-INF/spring.factories` de `judicial-service`) rechaza el arranque si el perfil `k6` se combina con `prod` o `dev`, si `K6_BOOTSTRAP_ENABLED != "true"`, o si `K6_COMPOSE_PROJECT_NAME` y `K6_BOOTSTRAP_NAMESPACE` no coinciden con `^scs-k6-[a-z0-9][a-z0-9-]{0,24}$`.
   - `BeneficiarioService.registrarSintetico()` vuelve a validar en tiempo de ejecución que `Environment` acepte `k6` y **no** acepte `prod` ni `dev`, y valida explícitamente `tipoIdentidad == "SINTETICO_K6"` y `^K6[A-F0-9]{6}$` antes de persistir *(formato pendiente de verificación: contradice `^K6-[A-F0-9]{32}$` de §2.1)*.

4. **Condiciones que impiden su activación fuera de `k6`:**
   - Perfil activo distinto de `k6` (incluidos `prod`, `dev`, `default`).
   - Activación simultánea de `k6` con `prod` o `dev` (abortada por `K6JudicialEnvironmentGuard` antes de levantar el contexto).
   - Ausencia o discrepancia de `K6_BOOTSTRAP_ENABLED=true`, `K6_COMPOSE_PROJECT_NAME` o `K6_BOOTSTRAP_NAMESPACE`.
   - Llamada al endpoint estándar `POST /api/v1/beneficiarios` con un identificador `K6...` (siempre rechazada por `@Pattern(regexp = "\\d{8}")`).

---

## 3. Modelo de amenaza, privacidad y limitaciones

- **Privacidad:** los identificadores `K6[A-F0-9]{6}` *(formato pendiente de verificación: contradice `^K6-[A-F0-9]{32}$` de §2.1)* y correos `k6-*@example.invalid` no representan personas reales ni datos personales.
- **Frontera de amenaza:** `K6JudicialEnvironmentGuard` protege la configuración Spring; la identidad real de la base de datos y daemon desechable sigue dependiendo de `launcher.py` (`k6_run_identity`) y de los controles de `compose.k6.yaml`.
- **Nota de despliegue (`compose.k6.yaml`):** cuando se autorice `TASK-64K` y se actualice `launcher-policy.json`, `compose.k6.yaml` deberá pasar `SPRING_PROFILES_ACTIVE=k6`, `K6_BOOTSTRAP_ENABLED`, y `K6_COMPOSE_PROJECT_NAME` / `K6_BOOTSTRAP_NAMESPACE` a `judicial-service` (actualizando `compose_sha256` bajo revisión).
