# Especificaciones SDD (Spec-Driven Development)

Esta carpeta contiene las **especificaciones** del Sistema Web de Consulta y Seguimiento de Depósitos Judiciales (SCS) de la Corte Superior de Justicia de Ayacucho, organizadas según el flujo de **Spec-Driven Development**:

```
requirements.md  ──►  design.md  ──►  tasks.md  ──►  código + pruebas  ──►  verificación
   (QUÉ)               (CÓMO)          (PASOS)        (services/, frontend/)   (CI, E2E, k6)
```

| Artefacto | Pregunta que responde | Contenido |
|---|---|---|
| `requirements.md` | ¿Qué debe hacer el sistema y para quién? | Historias de usuario y criterios de aceptación en formato **EARS** (`CUANDO … EL SISTEMA DEBERÁ …`), con trazabilidad a `RF-xx` / `RNF-xx` del documento original. |
| `design.md` | ¿Cómo se construye? | Arquitectura, componentes, contratos REST/eventos, modelo de datos, manejo de errores, decisiones y estrategia de pruebas. |
| `tasks.md` | ¿En qué pasos se implementa y cómo se verifica? | Plan de implementación en tareas atómicas con casillas (`[x]` hecho, `[ ]` pendiente), cada una enlazada a los criterios de aceptación que cubre y a la prueba que la verifica. |

## Módulos (una spec por capacidad)

| # | Spec | Servicio(s) | Requisitos originales |
|---|---|---|---|
| 01 | [Identidad y acceso](01-identidad-y-acceso/) | `identity-service`, `api-gateway`, frontend | RF-01..RF-05, RF-40, RNF-01, RNF-03, RNF-04 |
| 02 | [Expedientes, beneficiarios y asociaciones](02-expedientes-beneficiarios-asociaciones/) | `judicial-service` | RF-06..RF-08, RF-11, RF-12, RF-38 |
| 03 | [Depósitos y validación de cuatro ojos](03-depositos-y-cuatro-ojos/) | `judicial-service`, frontend | RF-13, RF-15..RF-19, RF-21..RF-26, RF-39 |
| 04 | [Portal del beneficiario y reportes PDF](04-portal-beneficiario-y-reportes/) | `judicial-service`, frontend | RF-09, RF-10, RF-14, RF-19, RF-20, RF-27..RF-31, RNF-11, RNF-12, RNF-14 |
| 05 | [Eventos Outbox y proyecciones de reportes](05-eventos-outbox-y-proyecciones/) | `judicial-service`, RabbitMQ, `reports-service` | RF-39, RNF-09, RNF-15 |
| 06 | [Despliegue en la nube, caché y calidad](06-despliegue-nube-cache-y-calidad/) | Infraestructura (Azure, Caddy, Docker), CI/CD, E2E, k6 | RNF-02, RNF-06..RNF-10, RNF-17..RNF-20 |

## Cómo se usan estas specs

1. **Requisitos primero.** Toda funcionalidad nueva empieza agregando una historia y sus criterios EARS en el `requirements.md` del módulo (o en una spec nueva `NN-nombre/`).
2. **Diseño revisado.** Se actualiza `design.md` con los componentes, contratos y datos afectados antes de escribir código.
3. **Tareas pequeñas y verificables.** Se agregan tareas a `tasks.md`; cada tarea cita los criterios (`_Requisitos: 2.1, 2.3_`) y la prueba que la cierra.
4. **Implementación y verificación.** Una tarea solo se marca `[x]` cuando su prueba pasa en la CI (`.github/workflows/ci.yml`) o, para lo desplegado, en las pruebas E2E/k6 contra el entorno de Azure.
5. **Trazabilidad.** La matriz completa requisito → diseño → implementación → prueba está en [`docs/architecture/04-trazabilidad-requisitos.md`](../docs/architecture/04-trazabilidad-requisitos.md).

## Origen de las specs

- **Base del desarrollo:** [`docs/Documento_Original_v0.docx`](../docs/Documento_Original_v0.docx), elaborado al inicio del proyecto, con los requisitos `RF-01..RF-40` y `RNF-01..RNF-20`, los casos de uso `CU-01..CU-40`, los criterios de aceptación, el modelo de datos y los diagramas UML. Cada `requirements.md` de esta carpeta organiza por módulo esos requisitos y conserva su numeración.
- **Diseño y ejecución:** las decisiones de diseño y su implementación se registraron en las tareas `TASK-JUD-xx`, `TASK-UXxx` y `TASK-77F` (ver [`docs/`](../docs/) y las pruebas `TaskUx*`); cada `design.md` y `tasks.md` las resume y las enlaza con el código y las pruebas.
- **Estado real:** las tareas marcadas `[x]` están implementadas y verificadas por pruebas; las marcadas `[ ]` siguen pendientes y así se indican.

## Documentos relacionados

- [01 — Arquitectura y SDD](../docs/architecture/01-arquitectura-sistema-y-sdd.md) · [02 — Contratos](../docs/architecture/02-contratos-servicios-y-eventos.md) · [03 — Seguridad, escalabilidad y observabilidad](../docs/architecture/03-seguridad-rbac-escalabilidad-observabilidad.md) · [04 — Trazabilidad](../docs/architecture/04-trazabilidad-requisitos.md)
- Decisiones: [ADR-015](../docs/decisiones/ADR-015-generacion-reportes-depositos-judicial-service.md), [ADR-016](../docs/architecture/decisions/)
- Despliegue: [`deploy/demo/`](../deploy/demo/) · Pruebas E2E: [`e2e/`](../e2e/) · Carga: [`performance/k6/`](../performance/k6/)
