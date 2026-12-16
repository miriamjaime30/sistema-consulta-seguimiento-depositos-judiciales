# Tareas — 05 Eventos Outbox y proyecciones de reportes

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Tabla `outbox_event` con correlación, versionado e índice único parcial v2 (`V1`–`V4`)
  - _Requisitos: 1.1, 1.5_ · Verifica: `OutboxEventInvariantsTest`, `OutboxVersioningTest`, `ExpedienteOutboxV2RealIntegrationTest`
- [x] 2. Publicador con `SKIP LOCKED`, fencing, publisher confirms/returns y reintentos con jitter
  - _Requisitos: 1.2–1.4_ · Verifica: `OutboxRabbitMqRealIntegrationTest`, `ExpedienteOutboxRabbitMqRealIntegrationTest`
- [x] 3. Sweeper de reservas vencidas
  - _Requisitos: 1.2_ · Verifica: `OutboxSweeperLifecycleIntegrationTest`, `OutboxSweeperTransactionIntegrationTest`
- [x] 4. Topología RabbitMQ: exchange topic, colas durables, DLX/DLQ por dominio
  - _Requisitos: 1.4_ · Verifica: `ExpedienteAmqpConsumerAndSweeperIntegrationTest`
- [x] 5. Esquema `reports_db`: recepción, deduplicación, anomalías, leases (`V1`–`V7`)
  - _Requisitos: 2.1–2.4_ · Verifica: `FlywayPostgreSqlIntegrationTest`, `SecurityDefinerPermissionsIntegrationTest`
- [x] 6. Canonización RFC 8785 y detección de duplicados y colisiones causales
  - _Requisitos: 2.1, 2.2_ · Verifica: `DeduplicationAndCausalCollisionIntegrationTest`, `DurableAnomalyPersistenceIntegrationTest`
- [x] 7. Leases con fencing token y recuperación del Inbox
  - _Requisitos: 2.3, 2.4_ · Verifica: `FencingAndLeaseIntegrationTest`, `InboxDurableRecoveryPostgreSqlIntegrationTest`
- [x] 8. Consultas de trazabilidad y métricas (`V8`)
  - _Requisitos: 3.1–3.3_ · Verifica: `V8ConsultasReportesPostgreSqlIntegrationTest`, `ReportsHttpProjectionEndToEndIntegrationTest`, `ExpedienteReportControllerSecurityTest`
- [x] 9. Prueba extremo a extremo Outbox → RabbitMQ → Inbox
  - Verifica: `OutboxToRabbitMqToInboxEndToEndIntegrationTest`
- [x] 10. Listener y sweeper del Inbox activados en el despliegue de Azure (`deploy/demo/compose.demo.yaml`)
- [ ] 11. Proyectar también eventos de depósitos y solicitudes en `reports-service` (hoy solo expedientes)
- [ ] 12. Contrato AsyncAPI formal de los eventos
