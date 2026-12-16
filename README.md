# Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (SCS)

[![CI](https://github.com/miriamjaime30/sistema-consulta-seguimiento-depositos-judiciales/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/miriamjaime30/sistema-consulta-seguimiento-depositos-judiciales/actions/workflows/ci.yml)

Proyecto académico del curso **Arquitectura de Software**. Caso de estudio: Corte Superior de Justicia de Ayacucho.

- **Estudiante:** Miriam Reyna Jaime Nuñez
- **Docente:** Mg. Ing. Richard Zapata Casaverde
- **Demo en línea:** https://scs-depositos-ayacucho.northcentralus.cloudapp.azure.com/

> Proyecto académico: no es un sistema oficial del Poder Judicial y los datos de la demo son ficticios.

## Qué resuelve

Permite que el beneficiario consulte el estado de sus depósitos judiciales y descargue su constancia, y que el personal judicial registre expedientes, beneficiarios y depósitos. Todo cambio sobre un depósito pasa por la **regla de cuatro ojos**: quien registra una solicitud no puede aprobarla; lo hace un validador distinto.

| Rol | Qué hace |
| --- | --- |
| Beneficiario | Ve solo sus propios expedientes y depósitos |
| Personal judicial | Registra expedientes, beneficiarios, depósitos y solicitudes |
| Validador | Aprueba, observa o rechaza las solicitudes de otro usuario |
| Administrador | Gestiona usuarios y revisa la auditoría |

## Arquitectura

```
Navegador ──HTTPS──> Caddy ──> React SPA (nginx)
                         └──> API Gateway ──> identity-service ──> identity_db
                                          ├─> judicial-service ──> judicial_db
                                          └─> reports-service  ──> reports_db
                     Redis (caché y protección de fuerza bruta) · RabbitMQ (eventos Outbox/Inbox)
```

- Microservicios **Spring Boot (Java 21)** con base de datos propia por servicio (PostgreSQL 16, 30 migraciones Flyway).
- **JWT RS256** emitido por `identity-service` y validado en el gateway; contraseñas con Argon2id.
- Eventos entre servicios con **Outbox** en el emisor e **Inbox con deduplicación** en el receptor.
- Caché **Cache-Aside** en Redis y caché HTTP de recursos estáticos.
- Frontend **React + TypeScript (Vite)**.
- Despliegue en una VM de **Azure** con Docker Compose, HTTPS automático (Caddy) y despliegue continuo por sondeo.

## Estructura del repositorio

| Carpeta | Contenido |
| --- | --- |
| [`services/`](services) | `api-gateway`, `identity-service`, `judicial-service`, `reports-service` |
| [`frontend/`](frontend) | Aplicación web React |
| [`specs/`](specs) | Especificaciones SDD por módulo (requisitos, diseño y tareas) |
| [`docs/`](docs) | Informe final, arquitectura, trazabilidad de requisitos y decisiones (ADR) |
| [`e2e/`](e2e) | Pruebas End to End con Playwright |
| [`performance/k6/`](performance/k6) | Pruebas de carga con k6 |
| [`deploy/demo/`](deploy/demo) | Despliegue de la demo en Azure |
| [`docker/`](docker) | Inicialización de PostgreSQL y otros recursos de contenedores |

## Calidad

- **1 259 pruebas automatizadas** (1 139 backend, 120 frontend), incluidas pruebas de integración con Testcontainers. Se ejecutan en cada cambio con GitHub Actions ([`ci.yml`](.github/workflows/ci.yml)).
- **Pruebas E2E** con Playwright contra el entorno desplegado ([`e2e.yml`](.github/workflows/e2e.yml)).
- **Pruebas de carga k6** de 5 a 100 usuarios virtuales: 102 948 solicitudes sin errores, p95 entre 35,9 y 50,5 ms (ver el [informe final](docs/informe-final-proyecto.md) y [`performance/k6/`](performance/k6)).
- Trazabilidad de los 60 requisitos en [`docs/architecture/04-trazabilidad-requisitos.md`](docs/architecture/04-trazabilidad-requisitos.md).

## Ejecución local

1. Infraestructura (PostgreSQL, Redis, RabbitMQ): ver [`docs/infraestructura-local.md`](docs/infraestructura-local.md).
   ```bash
   cp .env.example .env   # completar las contraseñas locales
   docker compose up -d
   ```
2. Servicios y frontend: cada carpeta de [`services/`](services) es un proyecto Maven (`./mvnw spring-boot:run`) y [`frontend/`](frontend) un proyecto npm (`npm ci && npm run dev`).
3. Despliegue completo en una VM: [`deploy/demo/README.md`](deploy/demo/README.md).

## Documentación principal

- [Informe final del proyecto](docs/informe-final-proyecto.md)
- [Arquitectura del sistema y SDD](docs/architecture/01-arquitectura-sistema-y-sdd.md)
- [Contratos de servicios y eventos](docs/architecture/02-contratos-servicios-y-eventos.md)
- [Seguridad, RBAC, escalabilidad y observabilidad](docs/architecture/03-seguridad-rbac-escalabilidad-observabilidad.md)
- Decisiones: [ADR-015](docs/decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md), [ADR-016](docs/architecture/decisions/ADR-016-identificador-sintetico-beneficiario-k6.md)
