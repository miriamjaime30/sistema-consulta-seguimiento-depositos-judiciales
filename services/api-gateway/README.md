# API Gateway — Sistema de Consulta y Seguimiento de Depósitos Judiciales

**Institución:** Corte Superior de Justicia de Ayacucho  
**Componente:** `services/api-gateway`  
**Puerto local por defecto:** `8080`  
**Runtime:** Java 21 LTS  
**Framework:** Spring Boot 3.3.6 / Spring Cloud Gateway 2023.0.3 (Leyton)  
**Pila de ejecución:** Reactiva no bloqueante (Spring WebFlux sobre Project Reactor y Netty)

---

## 1. Descripción y Propósito

El **API Gateway** constituye el punto de entrada unificado y perimetral para todos los clientes web y móviles del Sistema de Consulta y Seguimiento de Depósitos Judiciales. Proporciona:

1. **Enrutamiento perimetral L7:** Distribución de solicitudes HTTP hacia los microservicios del dominio institucional.
2. **Autenticación centralizada JWT RS256:** Validación de firmas criptográficas asimétricas y claims de emisor contra el endpoint JWKS de `identity-service`.
3. **Propagación íntegra de credenciales:** Reenvío exacto de la cabecera `Authorization: Bearer <JWT>` a los microservicios aguas abajo sin duplicar lógica de autorización RBAC ni mutar claims.
4. **Trazabilidad distribuida (Correlation ID):** Aceptación o generación automática de identificadores `X-Correlation-Id` (UUID v4) en cada petición, propagándolos a los servicios downstream y a los encabezados de respuesta del cliente.
5. **Políticas CORS centralizadas:** Control de orígenes permitidos (`http://localhost:3000`, `http://localhost:5173`), métodos, encabezados y credenciales.
6. **Resiliencia y respuestas de error estandarizadas (RFC 7807):** Captura de desconexiones (503 Service Unavailable), agotamiento de tiempos de espera (504 Gateway Timeout) y rechazos de seguridad (401 Unauthorized / 403 Forbidden) en formato `application/problem+json`.
7. **Monitoreo perimetral:** Exposición de endpoints de salud y diagnóstico vía Spring Boot Actuator (`/actuator/health`, `/actuator/info`).

---

## 2. Matriz de Enrutamiento

| Ruta / Patrón | Método(s) | Servicio Destino | Puerto | Seguridad / Autenticación |
|---|---|---|---|---|
| `/.well-known/jwks.json` | `GET` | `identity-service` | `8081` | **Público** (Sin token) |
| `/api/v1/auth/login` | `POST` | `identity-service` | `8081` | **Público** (Sin token) |
| `/api/v1/auth/refresh` | `POST` | `identity-service` | `8081` | **Público** (Sin token) |
| `/api/v1/auth/logout` | `POST` | `identity-service` | `8081` | **Protegido** (Requiere JWT) |
| `/api/v1/roles/**` | Todos | `identity-service` | `8081` | **Protegido** (Requiere JWT) |
| `/api/v1/permissions/**` | Todos | `identity-service` | `8081` | **Protegido** (Requiere JWT) |
| `/api/v1/users/**` | Todos | `identity-service` | `8081` | **Protegido** (Requiere JWT) |
| `/api/v1/expedientes/**` | Todos | `judicial-service` | `8082` | **Protegido** (Requiere JWT) |
| `/api/v1/depositos/**` | Todos | `judicial-service` | `8082` | **Protegido** (Requiere JWT) |
| `/api/v1/beneficiarios/**` | Todos | `judicial-service` | `8082` | **Protegido** (Requiere JWT) |
| `/api/v1/asociaciones/**` | Todos | `judicial-service` | `8082` | **Protegido** (Requiere JWT) |
| `/api/v1/solicitudes-cambio/**` | Todos | `judicial-service` | `8082` | **Protegido** (Requiere JWT) |
| `/actuator/health/**` | `GET` | `api-gateway` (Local) | `8080` | **Público** |
| `/actuator/info` | `GET` | `api-gateway` (Local) | `8080` | **Público** |

> [!NOTE]
> **Estado de `reports-service` (Puerto 8083):**  
> Su integración HTTP en el Gateway se encuentra **diferida** hasta la ejecución de `TASK-REP-01`. Actualmente, `reports-service` opera exclusivamente como consumidor asíncrono de eventos RabbitMQ y no expone controladores REST.

---

## 3. Arquitectura de Seguridad

```
   [ Cliente Web / Móvil ]
              │
              ▼ (HTTPS / HTTP :8080)
   ┌────────────────────────────────────────────────────────┐
   │                     API GATEWAY                        │
   │                                                        │
   │  1. CorrelationIdGlobalFilter                          │
   │     - Valida / Genera X-Correlation-Id                 │
   │                                                        │
   │  2. CorsWebFilter                                      │
   │     - Valida Origin, Methods, Headers                  │
   │                                                        │
   │  3. Spring Security Reactive (WebFlux)                 │
   │     - ¿Ruta pública? -> Permite paso                   │
   │     - ¿Ruta protegida? -> Valida JWT RS256:            │
   │       * Consulta JWKS (http://localhost:8081/...)      │
   │       * Valida Issuer (https://pj.ayacucho.gob.pe/...)  │
   │       * Valida Expiración                              │
   │       * Si falla -> 401 Unauthorized (RFC 7807)        │
   │                                                        │
   │  4. Gateway Routing & Forwarding                       │
   │     - Reenvía Authorization: Bearer <JWT> intacto      │
   │     - Inyecta X-Correlation-Id aguas abajo             │
   └──────────┬─────────────────────────────────┬───────────┘
              │                                 │
              ▼ (:8081)                         ▼ (:8082)
   ┌──────────────────────┐          ┌──────────────────────┐
   │   identity-service   │          │   judicial-service   │
   │   (RBAC de usuarios) │          │  (RBAC de expedientes)│
   └──────────────────────┘          └──────────────────────┘
```

---

## 4. Variables de Entorno

| Variable | Descripción | Valor por Defecto |
|---|---|---|
| `SERVER_PORT` | Puerto de escucha HTTP del API Gateway | `8080` |
| `IDENTITY_SERVICE_URL` | URL base de `identity-service` | `http://localhost:8081` |
| `JUDICIAL_SERVICE_URL` | URL base de `judicial-service` | `http://localhost:8082` |
| `JWKS_URI` | URL del conjunto de claves públicas JWKS | `http://localhost:8081/.well-known/jwks.json` |
| `JWT_ISSUER_URI` | Emisor esperado en los claims del token JWT | `https://pj.ayacucho.gob.pe/identity` |
| `CORS_ALLOWED_ORIGINS` | Orígenes HTTP permitidos (separados por coma) | `http://localhost:3000,http://localhost:5173` |
| `GATEWAY_CONNECT_TIMEOUT_MS` | Timeout de conexión TCP hacia servicios (ms) | `3000` |
| `GATEWAY_RESPONSE_TIMEOUT` | Timeout de respuesta HTTP de servicios | `5s` |

---

## 5. Respuestas de Error Uniformes (RFC 7807)

Ante cualquier fallo perimetral, el Gateway retorna un cuerpo JSON bajo la especificación **RFC 7807 Problem Details** con cabecera `Content-Type: application/problem+json` y el encabezado `X-Correlation-Id`:

### A. 401 Unauthorized (Token ausente, inválido o expirado)
```json
{
  "type": "https://pj.ayacucho.gob.pe/errors/unauthorized",
  "title": "No autorizado",
  "status": 401,
  "detail": "Token de autenticación ausente, expirado o no válido.",
  "instance": "/api/v1/expedientes",
  "timestamp": "2026-11-23T21:40:00Z",
  "correlationId": "8f2a1b9c-4d3e-4f5a-b6c7-d8e9f0a1b2c3"
}
```

### B. 503 Service Unavailable (Microservicio destino caído)
```json
{
  "type": "https://pj.ayacucho.gob.pe/errors/service-unavailable",
  "title": "Servicio no disponible",
  "status": 503,
  "detail": "El servicio de destino no se encuentra disponible temporalmente.",
  "instance": "/api/v1/expedientes",
  "timestamp": "2026-11-23T21:40:00Z",
  "correlationId": "8f2a1b9c-4d3e-4f5a-b6c7-d8e9f0a1b2c3"
}
```

### C. 504 Gateway Timeout (Microservicio no responde a tiempo)
```json
{
  "type": "https://pj.ayacucho.gob.pe/errors/gateway-timeout",
  "title": "Tiempo de espera agotado",
  "status": 504,
  "detail": "El servicio de destino no respondió en el tiempo establecido.",
  "instance": "/api/v1/expedientes",
  "timestamp": "2026-11-23T21:40:00Z",
  "correlationId": "8f2a1b9c-4d3e-4f5a-b6c7-d8e9f0a1b2c3"
}
```

---

## 6. Compilación y Pruebas Automatizadas

El módulo incluye una suite de pruebas automatizadas y aisladas que cubren 12 escenarios de integración sin depender de infraestructura externa:

```bash
# Ejecutar suite de pruebas con Maven Wrapper
./mvnw clean test

# Compilar empaquetado JAR ejecutable
./mvnw clean package -DskipTests
```

### Matriz de Pruebas Automatizadas (12/12):
1. **Context Startup:** Inicialización correcta del contexto WebFlux y Netty.
2. **Identity Routing:** Enrutamiento público a `/api/v1/auth/login`.
3. **Judicial Routing:** Enrutamiento a `/api/v1/expedientes` con JWT válido.
4. **Token Propagation:** Reenvío verbatim de la cabecera `Authorization: Bearer <JWT>`.
5. **Signature Validation:** Rechazo 401 RFC 7807 ante firma RS256 inválida o ajena al JWKS.
6. **Expiration Validation:** Rechazo 401 RFC 7807 ante token expirado.
7. **Issuer Validation:** Rechazo 401 RFC 7807 ante token con emisor no institucional.
8. **Public Access:** Acceso sin token permitido a `/login` y `/.well-known/jwks.json`.
9. **Correlation ID:** Generación de UUID si falta cabecera y preservación si es provista.
10. **CORS Preflight:** Validación de `OPTIONS` con `Origin`, métodos y credenciales.
11. **Timeout 504:** Conversión a 504 Gateway Timeout RFC 7807 ante retardo aguas abajo.
12. **Service Unavailable 503:** Conversión a 503 RFC 7807 ante desconexión del microservicio.

---

## 7. Ejecución Local

Para levantar el API Gateway de manera independiente:

```bash
# Usando Maven Wrapper
./mvnw spring-boot:run
```

Para verificar su estado de salud:
```bash
curl http://localhost:8080/actuator/health
```
Respuesta esperada:
```json
{"status":"UP"}
```
