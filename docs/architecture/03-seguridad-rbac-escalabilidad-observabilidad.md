# 03 — Seguridad, RBAC, Escalabilidad, CI/CD y Observabilidad

**Repositorio:** `TASK-62K-rewrite` (rama `task-62e-sanitized`, HEAD `012ecdddd623f2a511e5c7eebaae3a0862833028`)  
**Criterio documental:** se distinguen explícitamente los controles **implementados en código** de los **parciales** o **planificados/no desplegados**.

---

## 1. Seguridad, autenticación y RBAC

### 1.1. Autenticación JWT RS256 y publicación JWKS
- **Emisión (`identity-service`):** `TokenServiceImpl.java` firma *access tokens* con clave privada **RSA (RS256)** y emisor `https://pj.ayacucho.gob.pe/identity` (`JwtProperties` / `application.yml`).
- **Publicación JWKS:** `JwksController.java` expone `GET /.well-known/jwks.json` con la clave pública RSA para verificación sin secretos simétricos compartidos.
- **Validación en bordes y servicios:** `api-gateway` (`SecurityConfig.java`, Resource Server WebFlux) y los servicios downstream (`judicial-service`, `reports-service`) validan firma RS256, emisor y expiración contra `JWKS_URI`.

### 1.2. Ciclo de Access Token y Refresh Token
- **Access Token:** TTL estricto de **`900` segundos (`15 minutos`)** (`app.jwt.access-token-expiration-seconds: 900` en `identity-service/application.yml`). El frontend almacena sesión en `sessionStorage` (`AUTH_TOKEN_STORAGE_KEY`).
- **Refresh Token:** TTL configurable de **`7` días** (`refresh-token-expiration-days: 7`), persistido en `identity_db` (`RefreshToken.java`) con **rotación en cada `/api/v1/auth/refresh`** y revocación en `/logout`. Ante reutilización de un token ya rotado/revocado, `TokenServiceImpl` dispara `TokenCompromisedException` e invalida la familia de tokens.
- **Recuperación de contraseña:** token efímero de **`15 minutos`** (`token-expiration-minutes: 15`) protegido por límite distribuido Redis (`request-max-per-ip: 5`).

### 1.3. Autorización RBAC y principio de cuatro ojos
- **Roles definidos en migraciones Flyway (`V2`, `V6` de `identity_db`) y frontend:** `ADMINISTRADOR`, `PERSONAL_JUDICIAL`, `PERSONAL_VALIDADOR`, `BENEFICIARIO`.
- **Autoridades granulares (`@PreAuthorize`):** `DEPOSITO_REGISTRAR`, `DEPOSITO_CONSULTAR`, `DEPOSITO_VALIDAR`, `EXPEDIENTE_CONSULTAR`, `BENEFICIARIO_VINCULAR_USUARIO`, `ASOCIACION_CONSULTAR`, `ASOCIACION_REVOCAR_SOLICITAR`, `ASOCIACION_REVOCAR_VALIDAR`, `AUDITORIA_IDENTITY_CONSULTAR`, `REPORTE_CONSULTAR`, `BENEFICIARIO_EXPEDIENTE_CONSULTAR`, `BENEFICIARIO_DEPOSITO_CONSULTAR`, `REPORTE_PROPIO_CONSULTAR`.
- **Principio de cuatro ojos (`SolicitudCambioController` / `SolicitudCambioService` / `SolicitudesValidacionPanel.tsx`):**
  - El solicitante (`idUsuarioRegistra` tomado del JWT) no puede aprobar, observar ni rechazar su propia solicitud.
  - La validación de revocación de asociaciones exige `ASOCIACION_REVOCAR_VALIDAR` (separada de `DEPOSITO_VALIDAR`), verificada tanto en backend (`403` si solicita `tipoCambio=REVOCACION_ASOCIACION` sin permiso) como en frontend.

### 1.4. Seguridad en API Gateway y protección de datos personales
- **Saneamiento de cabeceras (`UntrustedIdentityHeadersGlobalFilter.java`):** elimina incondicionalmente `X-User-*`, `X-User`, `X-Roles`, `X-Authorities`, `X-Forwarded-User` y `X-Diagnostic-Key` en toda petición entrante para impedir suplantación de identidad frente a microservicios internos.
- **Correlación (`CorrelationIdGlobalFilter.java`):** propaga o genera `X-Correlation-Id`.
- **Protección de datos personales:** el portal de beneficiarios (`/mis-expedientes`, `/mis-depositos`) resuelve la identidad exclusivamente desde el `sub` del JWT validado, nunca desde parámetros de query/ruta manipulables; los errores HTTP devuelven mensajes sanitizados sin *stack traces*; en perfil `k6` se prohíben DNIs ficticios `\d{8}` usando identidad sintética tipada (`ADR-016`).

---

## 2. Redis y estrategia de caché

- **Implementado actualmente:** Redis 7 (`StringRedisTemplate`) está integrado **únicamente en `identity-service`** para:
  1. **Protección contra fuerza bruta** (`BruteForceProtectionServiceImpl.java`: máximo `5` intentos en ventana de `15` min, bloqueo de `30` min).
  2. **Rate-limiting de recuperación de contraseña** (`PasswordRecoveryRateLimitServiceImpl.java`: máximo `5` solicitudes por IP en `15` min).
- **Cache-Aside en consultas judiciales/reportes:** **PLANIFICADO / NO IMPLEMENTADO**. No existen anotaciones `@Cacheable`, `CacheManager` ni uso de `RedisTemplate` en `judicial-service` ni `reports-service`.

---

## 3. Escalabilidad e infraestructura asíncrona

- **Frontend:** Artefacto estático SPA preparado para servirse con Nginx (`frontend/Dockerfile`); al no mantener estado podría escalarse horizontalmente, capacidad prevista que no ha sido desplegada ni medida.
- **API Gateway y microservicios:** servicios *stateless* respecto a sesiones HTTP (JWT RS256 validado vía JWKS).
  - `identity-service` externaliza estado de bloqueos en Redis y tokens en `identity_db`.
  - `judicial-service` está diseñado para admitir varias réplicas del publicador Outbox mediante reserva atómica `FOR UPDATE SKIP LOCKED` y *fencing token* (`OutboxPublisherService.java`); capacidad prevista, no desplegada ni probada con varias instancias.
  - `reports-service` coordina consumidores concurrentes mediante *leases* y *fencing tokens* monotónicos en `reports_db` (`LeaseFencingRepository`).
- **Bases de datos:** en `compose.yaml` local corren en una única instancia PostgreSQL con 3 bases lógicas aisladas; la separación en instancias gestionadas independientes por servicio queda para despliegue productivo (**planificado**).
- **RabbitMQ:** colas durables por dominio (`depositos`, `solicitudes`, `expedientes`) con DLX/DLQ dedicados sin ciclos.

---

## 4. CI/CD: flujo real y limitaciones

Configurado en `.github/workflows/ci.yml` sobre `pull_request` y `push` a `main`:
1. **Job `backend` (matriz `identity-service`, `judicial-service`, `reports-service`, `api-gateway` en `ubuntu-24.04`, Java 21):**
   - Ejecuta `bash ./mvnw --batch-mode --no-transfer-progress verify` (unitarias + integración con Docker/Testcontainers excepto `api-gateway`).
   - Construye imagen Docker local con `Dockerfile.backend` (**sin publicar** a registry) y sube reportes Surefire/Failsafe por 14 días.
2. **Job `frontend` (`ubuntu-24.04`, Node 22):**
   - Ejecuta `npm ci`, `npm run lint` (`oxlint`), `npm test` (Vitest + reporte JUnit), `npm run build` (`tsc -b && vite build`) y `docker build` (**sin publicar**).
- **Limitaciones reales de CI/CD:** no existe CD (despliegue continuo), no se publican imágenes ni `RepoDigests`, no se ejecutan pruebas E2E de navegador real (Playwright/Cypress) ni pruebas de rendimiento k6 (`TASK-64K` permanece `NO APTO`).

---

## 5. Observabilidad (implementado vs. planificado)

| Capacidad | Estado real | Evidencia / brecha |
|---|---|---|
| **Health checks (`/actuator/health`, probes)** | **Implementado** | Configurado en los 4 servicios y en `compose.yaml` (`show-details: never` en Gateway y Reports). En `identity-service` y `judicial-service`, `GET /actuator/health` es público pero solo devuelve el estado agregado; componentes y detalles se muestran únicamente al rol `ADMINISTRADOR` (`show-details`/`show-components: when-authorized`, `roles: ADMINISTRADOR`). |
| **Métricas Prometheus (`/actuator/prometheus`)** | **Parcial** | Expuesto en `identity-service` y `judicial-service` (`include: health,prometheus,info`), con métricas personalizadas `OutboxMetrics` en `judicial-service`; **restringido a `ROLE_ADMINISTRADOR`** (ver fila siguiente). **No expuesto** en `api-gateway` ni `reports-service` (`include: health,info`). |
| **Política de acceso a Actuator en `identity-service` y `judicial-service` (M2)** | **Implementado** | Solo `GET /actuator/health` es anónimo. El índice `/actuator`, `/actuator/info`, `/actuator/prometheus` y cualquier otra ruta `/actuator/**` exigen `ROLE_ADMINISTRADOR` (HTTP 401 sin token y 403 sin el rol, ambos RFC 7807). Sustituye el acceso anónimo a `info` y `prometheus` previsto en H-ID12-02/DT-10. Evidencia: `SecurityConfig.java` (Identity), `WebSecurityConfig.java` (Judicial) y `ActuatorSecurityIntegrationTest` en ambos servicios. |
| **Prometheus / Grafana / Loki (stack de recolección y tableros)** | **Planificado / No desplegado** | No existen servicios ni configuraciones de Prometheus, Grafana o Loki en `compose.yaml`, `compose.k6.yaml` ni `.github/workflows/ci.yml`. |
| **Trazas distribuidas y correlación** | **Parcial** | Existe propagación de `X-Correlation-Id` en `api-gateway` y `correlationId` en `JudicialEventEnvelope`, pero **no** hay OpenTelemetry/Zipkin/Jaeger configurado. |

---

## 6. Limitaciones conocidas y roadmap

1. **Observabilidad:** habilitar `/actuator/prometheus` en `api-gateway` y `reports-service`, desplegar Prometheus + Grafana + Loki y exportar trazas distribuidas (OpenTelemetry). Como `/actuator/prometheus` exige `ROLE_ADMINISTRADOR`, el despliegue del recolector deberá definir cómo se autentica (credencial de servicio) o trasladar Actuator a un puerto de gestión interno (`management.server.port`).
2. **Rendimiento (`TASK-64K`):** aprovisionar VM Linux desechable independiente, poblar `RepoDigests` reales en `performance/k6/launcher-policy.json` y ejecutar `smoke`/`load`/`stress` tras cumplir `docs/k6/infrastructure-readiness-01.md`.
3. **Caché de lectura y pruebas E2E:** evaluar Cache-Aside en Redis para lecturas frecuentes en `judicial-service`/`reports-service` y añadir pruebas E2E reales en navegador (Playwright) en CI.
