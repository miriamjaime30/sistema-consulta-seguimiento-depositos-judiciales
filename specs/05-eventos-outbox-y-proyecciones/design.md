# Diseño — 05 Eventos Outbox y proyecciones de reportes

## Visión general

```mermaid
flowchart LR
    subgraph judicial-service
      UC[Caso de uso @Transactional] -->|misma TX| OB[(outbox_event)]
      PUB[OutboxPublisherService<br/>SKIP LOCKED + fencing] --> OB
      SW1[OutboxSweeperService] --> OB
    end
    PUB -->|publisher confirms| EX{{scs.judicial.events<br/>Topic exchange}}
    EX -->|judicial.expediente.#| Q1[expediente-eventos.queue]
    EX -->|judicial.deposito.#| Q2[deposito-eventos.queue]
    EX -->|judicial.solicitud.#| Q3[solicitud-eventos.queue]
    Q1 -.->|rechazo| DLQ1[(expediente DLQ)]
    subgraph reports-service
      C[ExpedienteEventoConsumer] --> IN[(Inbox durable)]
      IN --> P[InboxEventProcessor<br/>lease + fencing + RFC 8785]
      P --> PR[(proyecciones reports_db)]
      P --> AN[(anomalías REQUIRES_NEW)]
      SW2[InboxSweeperService] --> IN
    end
    Q1 --> C
    PR --> API["GET /api/v1/reports/..."]
```

## Componentes

| Componente | Detalle |
|---|---|
| `OutboxService` | Inserta el evento en la transacción del caso de uso; valida invariantes (`OutboxEventInvariantsTest`). |
| `OutboxPublisherService` | Cada 5 s, lote de 10, lease de 60 s; confirms + returns; reintentos *Full Jitter*. |
| `OutboxSweeperService` | Libera reservas vencidas (cada 30 s). |
| `JudicialEventEnvelope` | Sobre canónico versionado (`1.0` / `2.0`). |
| `ExpedienteEventoConsumer` | Listener AMQP (`RABBITMQ_LISTENER_ENABLED`, activado en el despliegue de Azure). |
| `InboxEventProcessor`, `EventIngestionService` | Deduplicación, detección de colisiones causales, proyección. |
| `LeaseFencingRepository` | Leases con token monotónico. |
| `ExpedienteReportController` | `timeline`, `resumen`, `events/{id}/status`, `anomalies/metrics`. |

Topología completa y contratos: [`docs/architecture/02-contratos-servicios-y-eventos.md` §3](../../docs/architecture/02-contratos-servicios-y-eventos.md).

## Decisiones

| Decisión | Alternativa descartada | Motivo |
|---|---|---|
| Transactional Outbox | Publicar a RabbitMQ dentro del caso de uso | Sin 2PC no se puede garantizar BD + broker a la vez. |
| At-least-once + Inbox idempotente | Exactly-once | No es alcanzable de forma realista; la idempotencia es más simple y verificable. |
| Bases de datos separadas por servicio | Una BD compartida | Cada servicio evoluciona su esquema (Flyway propio) sin acoplarse. |
| Fencing tokens | Solo leases | Un proceso pausado (GC, red) podría escribir con un lease vencido. |

## Estrategia de pruebas

- judicial-service: `OutboxEventInvariantsTest`, `OutboxVersioningTest`, `OutboxRabbitMqRealIntegrationTest`, `ExpedienteOutboxRabbitMqRealIntegrationTest`, `OutboxSweeperLifecycleIntegrationTest`, `OutboxSweeperTransactionIntegrationTest`.
- reports-service: `JudicialEventContractTest`, `JudicialEventEnvelopeValidationTest`, `DeduplicationAndCausalCollisionIntegrationTest`, `FencingAndLeaseIntegrationTest`, `AdvisoryLocksConcurrencyIntegrationTest`, `DurableAnomalyPersistenceIntegrationTest`, `InboxDurableRecoveryPostgreSqlIntegrationTest`, `ExpedienteAmqpConsumerAndSweeperIntegrationTest`.
- Extremo a extremo: `OutboxToRabbitMqToInboxEndToEndIntegrationTest`, `ReportsHttpProjectionEndToEndIntegrationTest`.
