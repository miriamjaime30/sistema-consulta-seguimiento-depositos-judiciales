# Requisitos — 05 Eventos Outbox y proyecciones de reportes

## Introducción

Cuando cambia algo importante en `judicial-service` (expediente registrado o actualizado, depósito registrado o versionado, solicitud aprobada), el cambio debe llegar a `reports-service` para construir la línea de tiempo y los resúmenes, **sin perder eventos** aunque RabbitMQ o la base de datos fallen un momento.

## Glosario

- **Transactional Outbox:** el evento se guarda en `outbox_event` en la misma transacción que el cambio de negocio y se publica después.
- **Inbox durable:** `reports-service` registra cada evento recibido para procesarlo una sola vez.
- **At-least-once:** un evento puede llegar más de una vez, nunca cero veces; el consumidor debe ser idempotente.
- **Fencing token:** número creciente que impide que un proceso con un lease vencido escriba.

## Requisitos

### Requisito 1: Publicación confiable (CAP-05, RNF-09)

**Historia de usuario:** Como arquitecto, quiero que ningún cambio judicial se pierda en el camino a los reportes, para que la trazabilidad sea completa.

#### Criterios de aceptación

1. CUANDO un caso de uso modifica un agregado ENTONCES el sistema DEBERÁ insertar el evento en `outbox_event` dentro de la misma transacción; si la transacción falla, no DEBERÁ quedar evento.
2. EL publicador DEBERÁ reservar lotes con `FOR UPDATE SKIP LOCKED` para que varias réplicas no publiquen el mismo evento a la vez.
3. EL publicador DEBERÁ marcar un evento como publicado solo tras la confirmación de RabbitMQ (*publisher confirms*, `mandatory=true`).
4. SI la publicación falla ENTONCES el sistema DEBERÁ reintentar con *backoff* exponencial con *jitter* (máx. 5) y luego derivar a DLQ.
5. CADA evento DEBERÁ llevar `eventId`, `eventType`, `eventVersion`, `aggregateId`, `aggregateVersion` (≥ 1), `occurredAt`, `correlationId` y `payload`.

### Requisito 2: Consumo idempotente (RNF-09)

#### Criterios de aceptación

1. CUANDO llega un evento ya procesado (mismo `eventId` y contenido canónico RFC 8785) ENTONCES `reports-service` DEBERÁ descartarlo sin efectos.
2. SI llega un evento con el mismo `eventId` pero distinto contenido ENTONCES el sistema DEBERÁ registrarlo como anomalía (colisión) en una transacción independiente.
3. SI el consumidor se cae a mitad de proceso ENTONCES el *sweeper* DEBERÁ recuperar los eventos pendientes del Inbox.
4. EL procesamiento DEBERÁ usar leases con *fencing token* para que solo un proceso escriba cada agregado.

### Requisito 3: Consultas de trazabilidad (RF-39)

#### Criterios de aceptación

1. CUANDO un usuario con `REPORTE_CONSULTAR` pide `GET /api/v1/reports/expedientes/{id}/timeline` ENTONCES el sistema DEBERÁ devolver una instantánea por versión del expediente.
2. CUANDO pide `/resumen` ENTONCES el sistema DEBERÁ devolver el resumen proyectado.
3. CUANDO un administrador pide `/events/{eventId}/status` o `/anomalies/metrics` ENTONCES el sistema DEBERÁ devolver el estado de ingesta o las métricas de anomalías.
