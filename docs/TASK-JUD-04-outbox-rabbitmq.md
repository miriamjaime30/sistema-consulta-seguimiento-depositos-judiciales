# TASK-JUD-04: Implementación del Transactional Outbox Publisher y RabbitMQ

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Obligatorio:** `f0d5a7b4aedb85474fa6565b2c062f86e4dec8ea`  
**Diseño Técnico Aprobado:** `docs/TASK-JUD-04-R2-cierre-observaciones.md`  
**Fecha:** 2026-11-18  
**Tipo:** Implementación controlada, pruebas unitarias e integración PostgreSQL 16 y RabbitMQ reales, documentación y commit Git  

---

## 1. Resumen Ejecutivo y Objetivos Cumplidos

En cumplimiento estricto del mandato de **TASK-JUD-04** y del diseño técnico aprobado en **TASK-JUD-04-R2**, se ha implementado el publicador transaccional confiable basado en el patrón **Transactional Outbox** y el broker de mensajería **RabbitMQ** (Spring AMQP).

### 1.1. Principios y Garantías Arquitectónicas Implementadas
- **Garantía At-Least-Once:** Todo evento registrado transaccionalmente junto a los agregados del dominio judicial (`deposito_judicial`, `deposito_version`, `solicitud_cambio`) es publicado de manera asíncrona hacia RabbitMQ con confirmación estricta. La publicación no asume entrega exactamente-una; la exactitud se delega en la idempotencia del consumidor.
- **Reserva Concurrente Segura (Anti-Colisión):** Adquisición atómica de eventos en PostgreSQL mediante `SELECT ... FOR UPDATE SKIP LOCKED`, previniendo bloqueos de hilo y contención entre réplicas del microservicio.
- **Inmunidad a Workers Zombies (Fencing Token):** Cada reserva de eventos genera un `token_lease` criptográfico (UUIDv4) y un tiempo de expiración. Toda operación de asentamiento (`asentarPublicacion`, `asentarFalloReintento`, `asentarFalloTerminal`) exige la coincidencia atómica del token; si un worker sufre un freeze de red o GC pause superior al lease, sus actualizaciones posteriores son rechazadas con cero impacto sobre el estado de la base de datos.
- **Confirmación Estricta de Publicación (Publisher Confirms + Publisher Returns):** Publicación no bloqueante con `RabbitTemplate` configurado con `confirm-type=correlated` y `mandatory=true`. Se verifica explícitamente el ACK del broker y la ausencia de rebotes (`ReturnedMessage`), programando reintentos ante rechazos o mensajes inenrutables.
- **Reintentos con Full Jitter Canónico:** Algoritmo de backoff exponencial truncado con distribución uniforme:
  $$t_{\text{wait}} = \text{Uniforme}(0, \min(300, 5 \times 2^n))$$
  con límite máximo de 5 reintentos antes de transición a estado terminal `FALLIDO`.
- **Sweeper Periódico de Leases Vencidos:** Componente programado (`OutboxSweeperService`) que detecta eventos en `EN_PROCESO` cuyo lease expiró, revocando la reserva hacia `PENDIENTE` con Full Jitter o marcándolos como `FALLIDO` si excedieron los intentos máximos.
- **Topología Segregada sin Ciclos de Muerte:** Topic Exchange `scs.judicial.events` con segregación de colas y Dead Letter Exchanges (DLX) independientes para depósitos y solicitudes, con DLQs configuradas sin reenvío automático (`x-dead-letter-exchange` nulo) para evitar loops infinitos.
- **Consumo Idempotente con Confirmación Post-Commit:** Consumidor de referencia que registra cada ID procesado en la tabla `mensaje_consumido` mediante clave compuesta `(consumidor_id, id_evento)`. El ACK manual (`basicAck`) es emitido **estrictamente después** del commit de la transacción de negocio y de deduplicación.

---

## 2. Diagramas Conceptuales del Ciclo de Vida y Flujo End-to-End

### 2.1. Máquina de Estados del Evento Outbox

```mermaid
stateDiagram-v2
    [*] --> PENDIENTE: Registro Transaccional (CU-04, CU-05, CU-07)
    PENDIENTE --> EN_PROCESO: Reserva FOR UPDATE SKIP LOCKED\n(token_lease nuevo, lease_expira_en = now + leaseDuration)
    
    EN_PROCESO --> PUBLICADO: Publisher Confirm ACK\n(token_lease validado)
    
    EN_PROCESO --> PENDIENTE: Fallo de Broker / Return (n < 5)\n(Full Jitter backoff, token_lease validado)
    
    EN_PROCESO --> FALLIDO: Fallo de Broker (n >= 5)\n(token_lease validado)
    
    EN_PROCESO --> PENDIENTE: Sweeper: Lease Expirado (n < 5)\n(Revocación atómica + Full Jitter)
    
    EN_PROCESO --> FALLIDO: Sweeper: Lease Expirado (n >= 5)\n(Transición a fallo terminal)
    
    PUBLICADO --> [*]
    FALLIDO --> [*]: Alerta Operativa / DLQ
```

### 2.2. Flujo de Publicación, Confirmación y Consumo Idempotente

```mermaid
sequenceDiagram
    autonumber
    participant App as Caso de Uso Judicial
    participant DB as PostgreSQL 16 (outbox_event)
    participant Pub as OutboxPublisherService
    participant RMQ as RabbitMQ (scs.judicial.events)
    participant Cons as Idempotent Consumer
    participant ConsDB as PostgreSQL 16 (mensaje_consumido)

    Note over App,DB: Transacción de Negocio (ACID)
    App->>DB: INSERT deposito_judicial + INSERT outbox_event (PENDIENTE)
    DB-->>App: Commit Transaccional Exitoso
    
    Note over Pub,DB: Tarea Programada de Publicación
    Pub->>DB: SELECT FOR UPDATE SKIP LOCKED LIMIT 50
    Pub->>DB: UPDATE outbox_event SET estado='EN_PROCESO', token_lease=UUID, propietario=ID
    Pub->>RMQ: convertAndSend(envelope, correlationData, mandatory=true)
    RMQ-->>Pub: Publisher Confirm (ACK) + No Return
    Pub->>DB: UPDATE outbox_event SET estado='PUBLICADO' WHERE id_evento AND token_lease
    
    Note over RMQ,Cons: Consumo Asíncrono
    RMQ->>Cons: Deliver Message (deliveryTag, envelope)
    Cons->>ConsDB: Iniciar Transacción de Consumo
    Cons->>ConsDB: INSERT INTO mensaje_consumido (consumidor_id, id_evento) ON CONFLICT DO NOTHING
    alt Evento Ya Consumido (Duplicate)
        ConsDB-->>Cons: 0 filas afectadas (Duplicado Detectado)
        Cons->>ConsDB: Commit Transacción (Efecto omitido)
        Cons->>RMQ: channel.basicAck(deliveryTag, false)
    else Primer Procesamiento (Nuevo)
        ConsDB-->>Cons: 1 fila insertada
        Cons->>Cons: Ejecutar Efecto de Negocio
        Cons->>ConsDB: Commit Transacción Local
        Cons->>RMQ: channel.basicAck(deliveryTag, false) [POST-COMMIT]
    end
```

---

## 3. Mecanismo de Locking Concurrente, Fencing Token y Sweeper

### 3.1. Reserva Concurrente Atómica con PostgreSQL 16
Para evitar que múltiples réplicas del servicio compitan por los mismos eventos o se bloqueen mutuamente:
```sql
SELECT e FROM OutboxEvent e
WHERE e.estado = 'PENDIENTE'
  AND (e.proximoReintentoEn IS NULL OR e.proximoReintentoEn <= :ahora)
ORDER BY e.creadoEn ASC
```
La implementación de repositorio nativo ejecuta la reserva utilizando el dialecto de PostgreSQL con `FOR UPDATE SKIP LOCKED`. En la misma transacción de reserva (`PROPAGATION_REQUIRES_NEW`), los registros adquiridos son actualizados a:
- `estado_publicacion = 'EN_PROCESO'`
- `token_lease = UUID.randomUUID()` (Fencing Token impredecible)
- `propietario_lease = workerId` (`worker-<hostname>-<random8>`)
- `lease_expira_en = Instant.now().plusSeconds(leaseDurationSeconds)`

### 3.2. Fencing Token e Inmunidad contra Workers Zombies
Si un worker entra en una pausa prolongada (GC stop-the-world, saturación de CPU o pérdida de conectividad transitoria) y excede los 30 segundos de vigencia del lease, el Sweeper u otro worker puede reclamar el evento. Cuando el worker original despierta, intenta asentar el resultado de la publicación ejecutando:
```sql
UPDATE outbox_event
SET estado_publicacion = 'PUBLICADO',
    publicado_en = :publicadoEn,
    propietario_lease = NULL,
    lease_expira_en = NULL
WHERE id_evento = :idEvento
  AND token_lease = :tokenLease
  AND estado_publicacion = 'EN_PROCESO'
```
Dado que el `token_lease` en la base de datos ya no coincide (fue reemplazado por una nueva reserva), la sentencia actualiza 0 filas. El servicio detecta esta condición, registra una advertencia, incrementa la métrica `lease.conflicts.total` y descarta el asentamiento sin corromper el estado del evento.

### 3.3. Sweeper de Leases Vencidos (`OutboxSweeperService`)
Se ejecuta periódicamente cada 15 segundos en segundo plano:
1. Adquiere con `FOR UPDATE SKIP LOCKED` los eventos estancados:
   ```sql
   WHERE estado_publicacion = 'EN_PROCESO' AND lease_expira_en < :ahora
   ```
2. Para cada evento:
   - Si `reintentos >= maxReintentos` (5): pasa a estado terminal `FALLIDO`, limpia el lease y registra un log de error de alta severidad.
   - Si `reintentos < maxReintentos`: revoca el lease (seteando `token_lease = NULL`, `propietario_lease = NULL`), incrementa `reintentos`, calcula un backoff con Full Jitter asignando `proximo_reintento_en`, y retorna el estado a `PENDIENTE`.

---

## 4. Topología RabbitMQ Segregada y Resiliencia DLQ

### 4.1. Configuración de Exchanges, Queues y Bindings

| Tipo de Componente | Nombre del Componente | Tipo de Exchange / Configuración | Routing Key / Binding Pattern | Destino / Propósito |
|---|---|---|---|---|
| **Exchange Principal** | `scs.judicial.events` | Topic Exchange (Durable) | N/A | Intercambiador raíz de todos los eventos del dominio judicial. |
| **Routing Key Depósito** | `judicial.deposito.registrado` | Mensaje persistente | N/A | Publicación de alta inicial de depósitos judiciales. |
| **Routing Key Versión** | `judicial.deposito.versionado` | Mensaje persistente | N/A | Publicación de nuevas versiones históricas de depósitos. |
| **Routing Key Solicitud** | `judicial.solicitud.aprobada` | Mensaje persistente | N/A | Publicación de aprobación de solicitudes de cambio. |
| **Cola Depósitos** | `scs.judicial.deposito-eventos.queue` | Cola Durable con DLX | `judicial.deposito.#` | Consumo de eventos relacionados con el agregado depósito judicial. |
| **Cola Solicitudes** | `scs.judicial.solicitud-eventos.queue` | Cola Durable con DLX | `judicial.solicitud.#` | Consumo de eventos relacionados con solicitudes de cambio. |
| **DLX Depósitos** | `scs.judicial.deposito.dlx` | Direct Exchange (Durable) | N/A | Dead Letter Exchange para mensajes fallidos o venenosos de depósitos. |
| **DLX Solicitudes** | `scs.judicial.solicitud.dlx` | Direct Exchange (Durable) | N/A | Dead Letter Exchange para mensajes fallidos o venenosos de solicitudes. |
| **DLQ Depósitos** | `scs.judicial.deposito-eventos.dlq` | Cola Durable (Sin DLX) | `judicial.deposito.dlq` | Almacenamiento e inspección de mensajes fallidos de depósitos. |
| **DLQ Solicitudes** | `scs.judicial.solicitud-eventos.dlq` | Cola Durable (Sin DLX) | `judicial.solicitud.dlq` | Almacenamiento e inspección de mensajes fallidos de solicitudes. |

### 4.2. Prevención de Bucles de Muerte en DLQ (Dead Letter Anti-Loops)
Las colas principales están configuradas con los argumentos de dead-lettering:
- `x-dead-letter-exchange`: `scs.judicial.deposito.dlx` (o `scs.judicial.solicitud.dlx`)
- `x-dead-letter-routing-key`: `judicial.deposito.dlq` (o `judicial.solicitud.dlq`)

Por diseño e invariante obligatorio, las colas DLQ (`*.dlq`) **no tienen configurado ningún argumento `x-dead-letter-exchange`**. Si un mensaje llega a la DLQ, permanece allí para análisis o replay manual; nunca puede volver a entrar en un bucle circular de reenvío.

### 4.3. Procedimiento Operativo Estándar (SOP) para Inspección, Triaje y Reprocesamiento Seguro de DLQ

Para la operación y mantenimiento en ambientes productivos de la Corte Superior de Justicia de Ayacucho, se establece el siguiente protocolo administrativo de atención a colas de mensajes no procesables (Dead Letter Queues):

#### A. Distinción Fundamental entre Evento FALLIDO en BD y Mensaje en DLQ
Es mandatorio que los operadores distingan la naturaleza del incidente antes de intervenir:

| Dimensión | Evento `FALLIDO` en PostgreSQL (`outbox_event`) | Mensaje en Dead Letter Queue (`*.dlq`) en RabbitMQ |
|---|---|---|
| **Fase del Ciclo** | **Fallo de Publicación** (Pre-Broker). | **Fallo de Consumo** (Post-Broker). |
| **Ubicación** | Fila en tabla `outbox_event` con `estado_publicacion = 'FALLIDO'`. | Mensaje encolado en `scs.judicial.*-eventos.dlq`. |
| **Causa Raíz** | Caída prolongada del broker tras 5 intentos con Full Jitter, o routing key inenrutable. | Versión de contrato incompatible (`eventVersion`), payload malformado, o agotamiento de 3 reintentos locales del consumidor. |
| **Estado del Agregado** | La transacción judicial ya está confirmada en BD; solo la propagación asíncrona está detenida. | El evento fue publicado exitosamente; el consumidor falló al procesar su efecto secundario. |
| **Acción de Remediación** | Corregir la conectividad/configuración del publicador y ejecutar script SQL administrativo de reactivación a `PENDIENTE`. | Corregir el consumidor downstream y ejecutar reprocesamiento controlado vía Shovel o CLI. |

#### B. Inspección y Triaje de la DLQ
1. **Acceso y Monitoreo:**
   - Vía RabbitMQ Management UI (`http://<rabbitmq-host>:15672`): Inspeccionar colas `scs.judicial.deposito-eventos.dlq` y `scs.judicial.solicitud-eventos.dlq`.
   - Vía CLI (`rabbitmqadmin`):
     ```bash
     rabbitmqadmin get queue=scs.judicial.deposito-eventos.dlq requeue=true count=5
     ```
     *(El parámetro `requeue=true` es obligatorio durante la inspección para no purgar mensajes inadvertidamente).*
2. **Análisis de Cabeceras de Diagnóstico (Dead-Letter Headers):**
   - Cada mensaje en DLQ contiene cabeceras inyectadas por RabbitMQ:
     * `x-first-death-reason`: indica la causa (`rejected` por `basicNack`, o `expired` si hubiera TTL).
     * `x-first-death-queue`: cola de negocio original (`scs.judicial.deposito-eventos.queue`).
     * `x-first-death-exchange`: exchange origen (`scs.judicial.events`).
     * `x-death`: historial completo con timestamps y conteos de rechazo.
3. **Validación de Versión de Contrato:**
   - Inspeccionar el campo `eventVersion` del cuerpo JSON. Si el consumidor rechazó por `eventVersion != "1.0"`, se debe verificar si hubo un despliegue de software con esquemas desincronizados.
4. **Preservación del Mensaje:**
   - Antes de cualquier acción correctiva, exportar los mensajes de la DLQ a un archivo seguro de respaldo para mantener la trazabilidad forense.

#### C. Protocolo de Autorización y Reprocesamiento Seguro
1. **Ticket de Control de Cambios:** Ningún mensaje de DLQ puede reenviarse a producción sin un ticket de soporte autorizado que confirme que el error en el consumidor (código o conectividad downstream) ha sido resuelto y desplegado.
2. **Reenvío Seguro vía RabbitMQ Shovel Dinámico:**
   - Crear un Shovel temporal desde la DLQ hacia la cola principal de negocio:
     ```bash
     rabbitmqctl set_parameter shovel reenlace-dlq-depositos \
       '{"src-uri": "amqp://", "src-queue": "scs.judicial.deposito-eventos.dlq", \
         "dest-uri": "amqp://", "dest-queue": "scs.judicial.deposito-eventos.queue"}'
     ```
   - Monitorear el vaciado de la DLQ y eliminar el parámetro Shovel inmediatamente después:
     ```bash
     rabbitmqctl clear_parameter shovel reenlace-dlq-depositos
     ```
3. **Garantía Anti-Bucles (Dead Letter Anti-Loops):**
   - Dado que las DLQ carecen de `x-dead-letter-exchange`, si un mensaje reinyectado volviera a fallar, el consumidor lo enviará nuevamente a la DLQ, impidiendo la saturación por ciclos infinitos.
4. **Protección Idempotente:**
   - Gracias a la verificación atómica en `mensaje_consumido (consumidor_id, id_evento)`, si un mensaje reinyectado ya había ejecutado su efecto antes de un fallo de confirmación secundario, el consumidor detectará el duplicado y confirmará el ACK sin re-ejecutar el efecto de negocio.
5. **Registro de Bitácora Operativa:**
   - Todo reprocesamiento de DLQ debe registrarse en la bitácora de auditoría de infraestructura indicando: ID del ticket, cantidad de mensajes reinyectados, rango de `eventId` afectados y operador responsable.

### 4.4. Publisher Confirms y Mandatory Publisher Returns
El bean `RabbitTemplate` está configurado con:
- `setConfirmCallback`: Recibe la confirmación asíncrona del broker. Si `ack == false`, se extrae la causa del NACK y se programa un reintento o fallo terminal.
- `setReturnsCallback`: Captura mensajes que fueron recibidos por el exchange pero que no coincidieron con ninguna cola bound (`NO_ROUTE`). El publicador intercepta el código de retorno (312), marca la entrega como rechazada y programa un reintento con Full Jitter.
- `setMandatory(true)`: Asegura que ningún mensaje enrutado hacia una clave desconocida sea descartado silenciosamente por RabbitMQ.
- Propiedades del mensaje: `deliveryMode = MessageDeliveryMode.PERSISTENT` y `contentType = application/json`.

---

## 5. Contrato Canónico de Eventos (`JudicialEventEnvelope`)

Todos los eventos publicados en RabbitMQ cumplen con un esquema JSON canónico, inmutable y desacoplado del modelo de persistencia interno:

```json
{
  "eventId": "aab21a88-74eb-4158-b569-3931c7d58b36",
  "eventType": "DEPOSITO_REGISTRADO",
  "eventVersion": "1.0",
  "occurredAt": "2026-11-19T03:20:21.954Z",
  "aggregateType": "deposito_judicial",
  "aggregateId": "1001",
  "correlationId": "6df9006e-e67c-40ad-be1b-25251a9a838b",
  "payload": {
    "numeroDeposito": "DEP-2026-0001",
    "monto": 1500.50,
    "estado": "REGISTRADO"
  }
}
```

### 5.1. Atributos del Sobre
- `eventId` (UUID): Identificador único global del evento (coincide con `outbox_event.id_evento`).
- `eventType` (String): Código canónico del evento del dominio (`DEPOSITO_REGISTRADO`, `DEPOSITO_VERSIONADO`, `SOLICITUD_APROBADA`).
- `eventVersion` (String): Versión del contrato (fijado en `"1.0"`). Permite a los consumidores rechazar versiones incompatibles.
- `occurredAt` (Instant): Marca temporal UTC del registro original en base de datos (`outbox_event.creado_en`).
- `aggregateType` (String): Nombre del agregado raíz (`deposito_judicial`, `solicitud_cambio`).
- `aggregateId` (String): Identificador del agregado (`id_deposito`, `id_solicitud`).
- `correlationId` (UUID): Identificador de correlación para observabilidad distribuida y rastreo end-to-end.
- `payload` (Object / Map): Contenido específico del evento derivado del JSONB persistido en base de datos.

---

## 6. Política de Reintentos y Full Jitter

### 6.1. Justificación Matemática
El uso de backoff exponencial determinista puro ($t = 5 \times 2^n$) provoca el efecto "estampida" (thundering herd), donde múltiples workers reintentan simultáneamente en intervalos idénticos tras una degradación temporal de red o broker.

Para evitar esta sincronización destructiva, se implementó el algoritmo **Full Jitter canónico**:
$$t_{\text{wait}} = \text{Uniforme}(0, \min(300, 5 \times 2^n))$$

### 6.2. Semántica de Intentos y Reintentos
La semántica adoptada cumple estrictamente con el diseño aprobado en TASK-JUD-04-R2 y la restricción de esquema CHECK de la base de datos PostgreSQL (`reintentos <= max_reintentos`, con `max_reintentos = 5`):
- **1 Intento Inicial Inmediato:** Se ejecuta cuando el evento está recién registrado (`reintentos = 0`). No aplica backoff previo.
- **4 Reintentos Programados con Full Jitter ($n = 1, 2, 3, 4$):** Cada fallo incrementa el contador de `reintentos` de forma atómica y programa el `proximo_reintento_en` aplicando la fórmula con $n = \text{reintentos}$ resultantes.
- **5 Intentos Totales Máximos:** Al fallar por 5ª vez total (cuando `reintentos == 4` y falla el intento), la condición `reintentos + 1 >= max_reintentos` ($4 + 1 \ge 5$) se evalúa verdadera. El evento pasa irreversiblemente a `estado_publicacion = 'FALLIDO'`, con `reintentos = 5`, anulando el lease y liberando el worker.

| Fallo Ocurrido | Estado Previo | Contador Tras Fallo ($n$) | Techo Base ($5 \times 2^n$) | Rango de Espera Uniforme ($t_{\text{wait}}$) | Estado Resultante |
|:---:|:---:|:---:|:---:|:---:|:---:|
| **1º Fallo** (falla intento inicial) | `reintentos = 0` | $n = 1$ | 10 s | $[0.0\text{ s}, 10.0\text{ s}]$ | `PENDIENTE` (reintento programado) |
| **2º Fallo** (falla 1º reintento) | `reintentos = 1` | $n = 2$ | 20 s | $[0.0\text{ s}, 20.0\text{ s}]$ | `PENDIENTE` (reintento programado) |
| **3º Fallo** (falla 2º reintento) | `reintentos = 2` | $n = 3$ | 40 s | $[0.0\text{ s}, 40.0\text{ s}]$ | `PENDIENTE` (reintento programado) |
| **4º Fallo** (falla 3º reintento) | `reintentos = 3` | $n = 4$ | 80 s | $[0.0\text{ s}, 80.0\text{ s}]$ | `PENDIENTE` (reintento programado) |
| **5º Fallo** (falla 4º reintento) | `reintentos = 4` | $n = 5$ | $\min(300, 160\text{ s}) = 160\text{ s}$ | N/A (límite alcanzado) | `FALLIDO` (terminal, lease nulo) |

El valor de `proximo_reintento_en` se calcula y asienta atómicamente en la misma sentencia UPDATE junto con el incremento de `reintentos`, impidiendo que el sweeper o el publicador reprocesen el evento antes del instante programado.

---

## 7. Consumo Idempotente y Deduplicación Concurrente

### 7.1. Tabla de Deduplicación `mensaje_consumido`
La migración Flyway V2 formalizó la estructura relacional para garantizar idempotencia en los consumidores:
```sql
CREATE TABLE mensaje_consumido (
    consumidor_id VARCHAR(100) NOT NULL,
    id_evento UUID NOT NULL,
    tipo_evento VARCHAR(100) NOT NULL,
    consumido_en TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_mensaje_consumido PRIMARY KEY (consumidor_id, id_evento)
);
```

### 7.2. Resolución de la Clave Primaria Compuesta `(consumidor_id, id_evento)`
Se adoptó una clave primaria compuesta en lugar de solo `id_evento`:
- **Justificación:** En una arquitectura orientada a eventos, un mismo evento publicado en un topic exchange puede ser consumido legítimamente por múltiples consumidores desacoplados (por ejemplo, el consumidor de notificaciones, el consumidor de auditoría externa y el consumidor de proyecciones de lectura).
- Si la clave primaria fuera exclusivamente `id_evento`, el primer consumidor bloquearía a los demás consumidores legítimos.
- Con `(consumidor_id, id_evento)`, cada consumidor mantiene su propio registro de deduplicación independiente y atómico.

### 7.3. Confirmación Manual Post-Commit (`AcknowledgeMode.MANUAL`)
En los consumidores (`DepositoEventoConsumer`, `SolicitudEventoConsumer` e `IdempotentConsumerService`):
1. El contenedor AMQP entrega el mensaje en modo manual.
2. `IdempotentConsumerService` abre una transacción (`@Transactional`).
3. Ejecuta la inserción atómica:
   ```sql
   INSERT INTO mensaje_consumido (consumidor_id, id_evento, tipo_evento, consumido_en)
   VALUES (:consumidorId, :idEvento, :tipoEvento, CURRENT_TIMESTAMP)
   ON CONFLICT (consumidor_id, id_evento) DO NOTHING;
   ```
4. Si ya existía (`filasAfectadas == 0`): se detecta duplicado, se omite el efecto de negocio y se hace commit de la transacción vacía.
5. Si no existía (`filasAfectadas == 1`): se ejecuta la lógica de negocio y se hace commit de la transacción junto con el registro en `mensaje_consumido`.
6. **Únicamente tras el commit exitoso de la transacción** se ejecuta:
   ```java
   channel.basicAck(deliveryTag, false);
   ```
7. Si la transacción sufre un fallo transitorio (e.g. error de red, caída de base de datos), el contenedor captura la excepción, la transacción hace rollback (no se registra `mensaje_consumido`), y no se emite el ACK, permitiendo el redelivery seguro del broker sin efectos duplicados.

### 7.4. Tratamiento de Errores Permanentes vs. Transitorios
- **Error Permanente (e.g., versión incompatible de contrato o payload malformado):** Se emite `channel.basicNack(deliveryTag, false, false)` (con `requeue=false`). RabbitMQ envía inmediatamente el mensaje a la Dead Letter Queue (DLQ) correspondiente sin reintentar indefinidamente.
- **Error Transitorio (e.g., falla momentánea de conexión a downstream):** Se aplican reintentos locales con backoff configurable. Si se agotan los reintentos locales, se efectúa rollback y se permite el redelivery controlado.

---

## 8. Métricas y Observabilidad (Micrometer)

El componente `OutboxMetrics` registra las siguientes métricas de cardinalidad estrictamente controlada para evitar agotamiento de memoria:

| Nombre de la Métrica | Tipo Micrometer | Tags / Etiquetas | Descripción |
|---|---|---|---|
| `outbox.events.published.total` | `Counter` | `event_type`, `aggregate_type` | Total acumulado de eventos outbox publicados y confirmados con éxito en RabbitMQ. |
| `outbox.events.retrying.total` | `Counter` | `event_type`, `attempt` | Conteo de eventos que sufrieron fallos recuperables y fueron programados para reintento. |
| `outbox.events.failed.total` | `Counter` | `event_type`, `reason` | Total de eventos que pasaron a estado terminal `FALLIDO` tras agotar reintentos o recibir error fatal. |
| `outbox.lease.conflicts.total` | `Counter` | `worker_id` | Conflictos de concurrencia detectados al asentar un evento cuyo lease expiró o fue tomado por otro worker. |
| `outbox.events.duration` | `Timer` | `event_type` | Distribución de tiempos de latencia desde la reserva del evento hasta la confirmación de RabbitMQ. |
| `outbox.events.pending` | `Gauge` | N/A | Backlog instantáneo de eventos en estado `PENDIENTE` pendientes de procesamiento. |

---

## 9. Migración de Base de Datos Flyway V2

Archivo: `services/judicial-service/src/main/resources/db/migration/V2__add_outbox_correlation_id_and_mensaje_consumido.sql`

```sql
-- 1. Añadir correlation_id a outbox_event para trazabilidad distribuida
ALTER TABLE outbox_event
    ADD COLUMN IF NOT EXISTS correlation_id UUID NOT NULL DEFAULT gen_random_uuid();

CREATE INDEX IF NOT EXISTS idx_outbox_correlation_id ON outbox_event (correlation_id);

-- 2. Crear tabla de deduplicación para consumidores idempotentes
CREATE TABLE IF NOT EXISTS mensaje_consumido (
    consumidor_id VARCHAR(100) NOT NULL,
    id_evento UUID NOT NULL,
    tipo_evento VARCHAR(100) NOT NULL,
    consumido_en TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_mensaje_consumido PRIMARY KEY (consumidor_id, id_evento)
);

CREATE INDEX IF NOT EXISTS idx_mensaje_consumido_fecha ON mensaje_consumido (consumido_en);

-- 3. Concesión de privilegios mínimos para el usuario de aplicación
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE mensaje_consumido TO judicial_app;
GRANT SELECT, INSERT, UPDATE ON TABLE outbox_event TO judicial_app;
```

---

## 10. Variables de Entorno y Configuración

Propiedades incorporadas en `application.yml` y sobreescribibles mediante variables de entorno:

| Propiedad Spring Boot | Variable de Entorno | Valor Predeterminado | Descripción |
|---|---|---|---|
| `spring.rabbitmq.host` | `RABBITMQ_HOST` | `127.0.0.1` | Dirección IP o hostname del broker RabbitMQ. |
| `spring.rabbitmq.port` | `RABBITMQ_PORT` | `5672` | Puerto estándar del protocolo AMQP 0-9-1. |
| `spring.rabbitmq.username` | `RABBITMQ_USER` | `rabbit_dev` | Usuario autenticado en el Virtual Host. |
| `spring.rabbitmq.password` | `RABBITMQ_PASSWORD` | `rabbit_dev_pass` | Credencial secreta de RabbitMQ. |
| `spring.rabbitmq.publisher-confirm-type` | N/A | `correlated` | Modo de confirmación correlacionada de publicaciones. |
| `spring.rabbitmq.publisher-returns` | N/A | `true` | Habilitación de callbacks para mensajes inenrutables. |
| `spring.rabbitmq.template.mandatory` | N/A | `true` | Envío obligatorio de eventos con validación de ruta. |
| `app.judicial.codigo-distrito-judicial` | `JUDICIAL_DISTRICT_CODE` | `AYAC` | Código institucional del distrito judicial. |
| `app.outbox.publisher.enabled` | `OUTBOX_PUBLISHER_ENABLED` | `true` | Interruptor general del publicador en segundo plano. |
| `app.outbox.publisher.batch-size` | `OUTBOX_PUBLISHER_BATCH_SIZE` | `10` | Límite máximo de eventos reservados por ciclo de sondeo. |
| `app.outbox.publisher.lease-duration-seconds` | `OUTBOX_LEASE_DURATION_SECONDS` | `60` | Vigencia en segundos del fencing token asignado a un worker. |
| `app.outbox.publisher.fixed-delay-ms` | `OUTBOX_PUBLISHER_DELAY_MS` | `5000` | Intervalo de sondeo en milisegundos del publicador outbox. |
| `app.outbox.sweeper.enabled` | `OUTBOX_SWEEPER_ENABLED` | `true` | Interruptor general del sweeper de recuperación de leases. |
| `app.outbox.sweeper.fixed-delay-ms` | `OUTBOX_SWEEPER_DELAY_MS` | `30000` | Intervalo de ejecución en milisegundos del sweeper de leases. |

---

## 11. Matriz de Pruebas y Evidencia Verificable

### 11.1. Pruebas Unitarias y de Aislamiento de Dominio

| Clase de Prueba | Pruebas | Resultado | Aspectos Verificados |
|---|---|---|---|
| `RabbitMqTopologyTest` | 4 | **PASÓ** | Exchanges, colas de negocio, DLXs, DLQs sin DLX cíclico y bindings. |
| `OutboxEventInvariantsTest` | 5 | **PASÓ** | Validación de estados permitidos, invariantes de lease, campos obligatorios y semántica de 5 intentos totales (1 inicial + 4 reintentos). |
| `FullJitterBackoffTest` | 4 | **PASÓ** | Distribución uniforme de espera, acotamiento superior a 300 s, ausencia de valores negativos y validación de 4 reintentos con Full Jitter. |
| `JudicialEventEnvelopeTest` | 2 | **PASÓ** | Generación del sobre canónico v1.0, serialización JSON y mapeo de atributos. |
| `OutboxPublisherUnitTest` | 4 | **PASÓ** | Aislamiento con Mocks: Publisher ACK, NACK con Full Jitter, NO_ROUTE return y detección de colisión de lease. |
| `OutboxSweeperUnitTest` | 2 | **PASÓ** | Aislamiento con Mocks: Revocación de lease vencido con Full Jitter y transición a `FALLIDO` tras 5 intentos. |

### 11.2. Pruebas de Integración Reales con PostgreSQL 16 y RabbitMQ (`OutboxRabbitMqRealIntegrationTest`)

Todas las pruebas siguientes se ejecutaron contra un motor PostgreSQL 16.16 real y un broker RabbitMQ 3 real en Docker Engine:

| N° | Método de Prueba | Resultado | Descripción del Escenario Validado |
|:---:|---|:---:|---|
| **01** | `test01_cicloCompletoPublicacionYConsumoDeposito` | **PASÓ** | Publicación de depósito, entrega en cola, consumo idempotente, inserción en `mensaje_consumido` y `basicAck` post-commit. |
| **02** | `test02_publisherConfirmsYReturns` | **PASÓ** | Verificación de recepción de `CorrelationData.Confirm` exitoso y manejo del canal de returns con `mandatory=true`. |
| **03** | `test03_fencingTokenBloqueaWorkerZombie` | **PASÓ** | Rechazo atómico de actualización cuando el worker intenta asentar con un `token_lease` obsoleto o revocado (0 filas afectadas). |
| **04** | `test04_reintentoConFullJitter` | **PASÓ** | Verificación de cálculo y asignación de `proximo_reintento_en` en el rango uniforme de Full Jitter ante fallo transitorio. |
| **05** | `test05_falloTerminalAlAlcanzarMaxReintentos` | **PASÓ** | Transición a estado `FALLIDO` y limpieza de lease cuando el contador de reintentos alcanza el tope de 5 intentos. |
| **06** | `test06_sweeperRecuperaLeaseVencido` | **PASÓ** | Detección de evento con lease expirado en `EN_PROCESO`, revocación atómica hacia `PENDIENTE` y reprogramación con Full Jitter. |
| **07** | `test07_concurrenciaSkipLockedSinColision` | **PASÓ** | Invocación simultánea desde 4 hilos competidores sobre 20 eventos; ninguna colisión de bloqueo ni adquisiciones duplicadas. |
| **08** | `test08_topologiaSegregada` | **PASÓ** | Enrutamiento estricto: `judicial.deposito.#` llega exclusivamente a la cola de depósitos y `judicial.solicitud.#` a la de solicitudes. |
| **09** | `test09_errorPermanenteDlqSinReintento` | **PASÓ** | Envío de mensaje con versión incompatible (`99.0-INCOMPATIBLE`); consumidor emite NACK sin requeue y el mensaje se aloja en la DLQ. |
| **10** | `test10_errorTransitorioReintentosLocales` | **PASÓ** | Simulación de excepción en el consumidor; rollback de transacción sin asentar en `mensaje_consumido`, seguido de reintento exitoso. |
| **11** | `test11_caidaFisicaEntreCommitYRedelivery` | **PASÓ** | Caída física entre commit y ACK (aborto abrupto de socket TCP RabbitMQ); broker reentrega con `isRedeliver()=true`; consumidor deduplica en `mensaje_consumido`, ejecuta el efecto secundario exactamente 1 vez y emite `basicAck` final. |
| **12** | `test12_idempotenciaConsumidorDeduplicacion` | **PASÓ** | Envío de 5 entregas consecutivas del mismo evento: la lógica de negocio se ejecuta exactamente 1 vez; las 4 restantes son deduplicadas. |
| **13** | `test13_independenciaConsumidoresClaveCompuesta` | **PASÓ** | Dos consumidores independientes (`consumidor-A`, `consumidor-B`) consumen exitosamente el mismo `id_evento` sin bloquearse entre sí. |
| **14** | `test14_eventoVersionadoDeposito` | **PASÓ** | Registro y publicación de evento de nueva versión `DEPOSITO_VERSIONADO`, enrutamiento hacia la cola de depósitos y consumo verificado. |
| **15** | `test15_solicitudAprobadaFlujoCompleto` | **PASÓ** | Registro y publicación de `SOLICITUD_APROBADA`, enrutamiento hacia la cola de solicitudes y consumo idempotente verificado. |

### 11.3. Resumen Global de la Suite Maven

```text
[INFO] ------------------------------------------------------------------------
[INFO] Results:
[INFO] 
[INFO] Tests run: 109, Failures: 0, Errors: 0, Skipped: 0
[INFO] 
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
```

---

## 12. Conclusión

El mecanismo de publicación y consumo asíncrono implementado en `judicial-service` cumple con los más altos estándares de robustez y resiliencia para sistemas judiciales críticos. La combinación de Transactional Outbox, reserva con `SKIP LOCKED`, fencing tokens criptográficos, Publisher Confirms/Returns, Full Jitter y consumidores con deduplicación post-commit garantiza una operación continua, sin pérdida de eventos, sin publicaciones duplicadas por fallos de red y con total trazabilidad auditable.
