# TASK-JUD-04-R1 — Corrección del Diseño Técnico Antes de Implementar Outbox y RabbitMQ

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Esperado:** `f0d5a7b4aedb85474fa6565b2c062f86e4dec8ea`  
**Fecha:** 18 de noviembre de 2026  
**Tipo:** Revisión y corrección documental del diseño técnico (Exclusivamente documental)  

---

## 1. Contexto, Objetivos y Restricciones Operativas

### 1.1. Contexto
En la iteración TASK-JUD-03 se consolidó la persistencia transaccional de eventos de dominio dentro de la tabla `outbox_event` para depósitos, versiones y solicitudes de cambio. La tarea TASK-JUD-04 tiene como propósito implementar la publicación asíncrona y confiable de dichos eventos hacia RabbitMQ, garantizando entrega **at-least-once** y protegiendo al sistema judicial de duplicaciones indebidas, pérdidas silenciosas de eventos y colisiones entre trabajadores concurrentes.

El presente documento formaliza la revisión técnica profunda y la corrección de diseño exigidas en **TASK-JUD-04-R1**, estableciendo especificaciones matemáticas, SQL deterministas y topologías exactas antes de proceder con cualquier modificación de código.

### 1.2. Restricciones Operativas Estrictas
- **Carácter exclusivamente documental:** No se crea ni modifica código Java, configuración de aplicación ni infraestructura en esta tarea.
- **Inalterabilidad de Git:** No se ejecutan comandos `git add`, `git commit`, `git push`, `git reset` ni `git checkout`.
- **Preservación total del entorno:** Se preservan intactos los 10 archivos no comiteados en `services/identity-service/`, los archivos no rastreados (`.env.example`, `compose.yaml`, `docker/`), así como los contenedores preexistentes (`scs_postgres`, `scs_rabbitmq`, `scs_redis`) y sus volúmenes asociados.
- **Sin afirmaciones ficticias:** Ninguna prueba se declara ejecutada hasta que sea validada en la fase de implementación real.

---

## 2. Diagrama de Arquitectura y Flujo Transaccional

El despachador Outbox desacopla por completo la transacción de base de datos de la comunicación de red con RabbitMQ, evitando agotar el pool de conexiones JDBC ante eventuales latencias o caídas del broker.

```
┌────────────────────────────────────────────────────────────────────────────────────────┐
│                                 JUDICIAL SERVICE                                       │
│                                                                                        │
│  [ Servicio de Negocio ]                                                               │
│          │ (Misma TX de Negocio)                                                       │
│          ▼                                                                             │
│  ┌──────────────────┐                                                                  │
│  │   outbox_event   │ ◄─── (INSERT PENDIENTE, proximo_intento_en = now())              │
│  └──────────────────┘                                                                  │
│          ▲                                                                             │
│          │                                                                             │
│  [ Outbox Poller / Worker ]                                                            │
│     │ (Paso 1: TX DB Corta)                                                            │
│     ├─► Reclamo atómico con FOR UPDATE SKIP LOCKED                                    │
│     │   UPDATE outbox_event SET estado = 'EN_PROCESO', token_lease = :uuid,            │
│     │   reservado_por = :workerId, bloqueado_hasta = now() + 60s                       │
│     │   COMMIT TX 1                                                                    │
│     │                                                                                  │
│     │ (Paso 2: Operación de Red - CERO Transacción DB Abierta)                         │
│     ├─► RabbitTemplate.convertAndSend(exchange, routingKey, msg, correlationData)      │
│     │   Espera Confirm (ACK) + Valida ausencia de Return (Mandatory)                   │
│     │                                                                                  │
│     │ (Paso 3: TX DB Corta de Asentamiento con Fencing Token)                          │
│     ├─► Si ACK + No Return:                                                            │
│     │     UPDATE outbox_event SET estado = 'PUBLICADO', publicado_en = now()          │
│     │     WHERE id_evento = :id AND token_lease = :tokenLease                          │
│     │                                                                                  │
│     └─► Si NACK / Timeout / Return / Network Error:                                    │
│           UPDATE outbox_event SET estado = (CASE WHEN reintentos+1 >= max              │
│           THEN 'FALLIDO' ELSE 'PENDIENTE' END), reintentos = reintentos + 1,           │
│           proximo_intento_en = now() + backoff                                         │
│           WHERE id_evento = :id AND token_lease = :tokenLease                          │
│                                                                                        │
└──────────┼─────────────────────────────────────────────────────────────────────────────┘
           │ AMQP Protocol
           ▼ (Publish Confirms & Returns)
┌────────────────────────────────────────────────────────────────────────────────────────┐
│                                   RABBITMQ BROKER                                      │
│                                                                                        │
│  ┌───────────────────────────────┐                                                     │
│  │ Topic Exchange:               │                                                     │
│  │ scs.judicial.events           │                                                     │
│  └───────┬───────────────────────┘                                                     │
│          │                                                                             │
│          ├───────────────────────────────┐                                             │
│          │ Routing: judicial.deposito.#  │ Routing: judicial.solicitud.#               │
│          ▼                               ▼                                             │
│  ┌───────────────────────────────┐ ┌───────────────────────────────┐                   │
│  │ Cola Depósitos:               │ │ Cola Solicitudes:             │                   │
│  │ scs.judicial.deposito-eventos │ │ scs.judicial.solicitud-eventos│                   │
│  └───────┬───────────────────────┘ └───────┬───────────────────────┘                   │
│          │ DLX Routing                     │ DLX Routing                               │
│          │ judicial.deposito.dlq           │ judicial.solicitud.dlq                    │
│          ▼                                 ▼                                           │
│  ┌─────────────────────────────────────────────────────────────────┐                   │
│  │ Dead Letter Exchange: scs.judicial.dlx                          │                   │
│  └───────┬─────────────────────────────────┬───────────────────────┘                   │
│          ▼                                 ▼                                           │
│  ┌───────────────────────────────┐ ┌───────────────────────────────┐                   │
│  │ DLQ Depósitos:                │ │ DLQ Solicitudes:              │                   │
│  │ scs.judicial.deposito.dlq     │ │ scs.judicial.solicitud.dlq    │                   │
│  └───────────────────────────────┘ └───────────────────────────────┘                   │
└────────────────────────────────────────────────────────────────────────────────────────┘
```

---

## 3. Protocolo de Leasing y Fencing Token

### 3.1. Máquina de Estados Formal
El ciclo de vida del evento en `outbox_event` se rige por cuatro estados discretos y seis transiciones atómicas:

```
                  ┌──────────────────────────────────────────────┐
                  │                  PENDIENTE                   │
                  │   (token=NULL, lease=NULL, proximo<=now())   │
                  └──────────────────────┬───────────────────────┘
                                         │
                 T1: Reserva atómica     │ (FOR UPDATE SKIP LOCKED)
                 concesión nuevo lease   ▼
                  ┌──────────────────────────────────────────────┐
                  │                  EN_PROCESO                  │
                  │  (token=UUID, lease=now+60s, proximo=NULL)   │
                  └──────┬──────────────────┬─────────────────┬──┘
                         │                  │                 │
      T2: ACK broker     │  T3: NACK/Error  │   T4: Error     │ T5/T6: Lease vencido
      sin return y       │  transitorio y   │   fatal O       │ (Sweeper DML)
      lease vigente      │  reintentos+1    │   reintentos+1  │ T5: < max (a PENDIENTE)
                         │  < max           │   >= max        │ T6: >= max (a FALLIDO)
                         ▼                  ▼                 ▼
             ┌──────────────────┐    ┌──────────────┐   ┌──────────────────┐
             │    PUBLICADO     │    │  PENDIENTE   │   │     FALLIDO      │
             │ (Terminal Éxito) │    │  (Backoff)   │   │  (Terminal Fallo)│
             └──────────────────┘    └──────────────┘   └──────────────────┘
```

### 3.2. Requisitos de Cada Operación de Asentamiento
Toda sentencia DML que modifique un evento en estado `EN_PROCESO` debe validar obligatoriamente:
1. `id_evento = :idEvento` (identidad de la tupla).
2. `token_lease = :tokenLease` (**fencing token** criptográfico único generado en la reserva).
3. `estado_publicacion = 'EN_PROCESO'` (estado actual coherente).
4. `reservado_por = :workerId` (propietario nominal del lease).

### 3.3. Resolución de Carreras y Protección contra Trabajadores Zombies
Consideremos el siguiente escenario de carrera:
1. **Instante $t_0$:** El *Worker A* reserva el evento $E_1$ con `token_lease = UUID_A` y lease hasta $t_0 + 60\text{s}$.
2. **Instante $t_1$ ($t_0 + 10\text{s}$):** El *Worker A* envía el mensaje a RabbitMQ, pero sufre una pausa extrema de Stop-The-World por Garbage Collection durante 70 segundos.
3. **Instante $t_2$ ($t_0 + 61\text{s}$):** El lease de $E_1$ expira en la base de datos.
4. **Instante $t_3$ ($t_0 + 62\text{s}$):** El *Sweeper* o un *Worker B* ejecuta la consulta de recuperación/reserva. Constata que `bloqueado_hasta < now()` y reclama $E_1$, asignando un nuevo `token_lease = UUID_B` y `reservado_por = 'worker-B'`.
5. **Instante $t_4$ ($t_0 + 80\text{s}$):** El *Worker A* despierta de la pausa de GC. Recibe la confirmación ACK tardía de RabbitMQ y procede a ejecutar:
   ```sql
   UPDATE outbox_event
      SET estado_publicacion = 'PUBLICADO',
          token_lease = NULL,
          reservado_por = NULL,
          bloqueado_hasta = NULL,
          publicado_en = CURRENT_TIMESTAMP
    WHERE id_evento = 'E1'
      AND token_lease = 'UUID_A'
      AND estado_publicacion = 'EN_PROCESO'
      AND reservado_por = 'worker-A';
   ```
6. **Resultado:** La cláusula `token_lease = 'UUID_A'` no coincide (actualmente es `UUID_B`). **La consulta afecta exactamente 0 filas.**
7. **Acción del Worker Zombie:** El código de la aplicación verifica `if (filasAfectadas == 0)`. Registra un log de advertencia (`WARN: Fencing token revocado por expiración de lease. Descartando confirmación tardía de worker-A`), sin alterar el estado de la base de datos ni despojar del lease al *Worker B*.
8. **Consistencia de Red (At-Least-Once):** Es posible que el mensaje haya llegado a RabbitMQ dos veces (por Worker A y luego por Worker B). Esto es conforme con la garantía **at-least-once**. La deduplicación definitiva se delega a los consumidores downstream mediante la tabla `mensaje_consumido`.

---

## 4. Protocolo Publisher Confirms y Publisher Returns

### 4.1. El Riesgo Crítico del ACK Engañoso en AMQP
En el protocolo AMQP 0-9-1 implementado por RabbitMQ, un exchange de tipo `topic` o `direct` devuelve un mensaje de confirmación positiva `Basic.Ack` al publicador tan pronto como el exchange recibe el mensaje y valida su integridad, **incluso si ninguna cola coincide con la routing key y el mensaje es descartado internamente**.

> [!CAUTION]
> Si el publicador solo escucha `Publisher Confirms` (ACK) sin habilitar `mandatory = true` y sin verificar `Publisher Returns`, **un evento con una routing key mal configurada o sin colas suscritas se marcará como PUBLICADO en PostgreSQL, pero se perderá irreversiblemente en el broker sin llegar a ningún consumidor.**

### 4.2. Estrategia de Correlación Inequívoca
Para asociar de forma unívoca cada confirmación y retorno con su evento Outbox correspondiente:
1. Al instanciar `CorrelationData`, se le asigna como `id` el valor de `evento.getIdEvento().toString()`.
2. Se registra un `ReturnsCallback` global en `RabbitTemplate` que adjunta el mensaje retornado directamente al objeto `CorrelationData` mediante una referencia concurrente o mapa de correlación local.
3. Se publica el mensaje con la propiedad `mandatory = true` y modo de entrega persistente (`MessageProperties.PERSISTENT_TEXT_PLAIN`).
4. El worker espera la confirmación con timeout explícito (ej. 5000 ms):
   ```java
   CorrelationData.Confirm confirm = correlationData.getFuture().get(5000, TimeUnit.MILLISECONDS);
   ```

### 4.3. Condiciones Conjuntas Obligatorias para Marcar `PUBLICADO`
Un evento solo y exclusivamente puede asentarse como `PUBLICADO` si se cumplen **simultáneamente** las cuatro condiciones:
1. El broker devuelve `confirm.isAck() == true`.
2. El objeto `correlationData.getReturned()` es **estrictamente `null`** (ningún `Basic.Return` fue emitido para este mensaje).
3. El identificador de correlación coincide con el `id_evento` en proceso.
4. La ejecución del DML en PostgreSQL devuelve `filasAfectadas == 1` bajo el `token_lease` vigente.

### 4.4. Manejo de Casos de Falla en RabbitMQ

| Escenario de Falla | Comportamiento del Broker / Driver | Detección en Judicial Service | Acción en Outbox PostgreSQL |
|---|---|---|---|
| **Mensaje No Enrutable** (Routing key sin match) | Emite `Basic.Return` y luego `Basic.Ack`. | `correlationData.getReturned() != null`. | Tratar como fallo permanente o de configuración. No marcar `PUBLICADO`. Registrar error y reintentar/fallar según política. |
| **NACK del Broker** (Disco lleno, cola saturada con reject-publish) | Emite `Basic.Nack`. | `confirm.isAck() == false`. | Tratar como fallo transitorio. Transicionar a `PENDIENTE` con backoff exponencial. Incrementar `reintentos`. |
| **Timeout de Confirmación** | No responde en 5000 ms. | `TimeoutException` en `future.get()`. | Tratar como fallo transitorio. Descartar lease y programar reintento con backoff. |
| **Excepción de Red / Caída de Broker** | Socket cerrado, `AmqpException`. | Excepción capturada en bloque `try-catch`. | Tratar como fallo transitorio de infraestructura. Descartar lease y reprogramar con backoff. |

---

## 5. Política de Reintentos, Backoff y Jitter

### 5.1. PostgreSQL como Motor Primario de Reintentos
Para evitar la complejidad de reintentos concurrentes en múltiples capas, **PostgreSQL es el único orquestador de reintentos del publicador Outbox**. No se configuran bucles cerrados de reintento en RabbitMQ para la fase de publicación.

### 5.2. Regla de Contabilización Exacta de Reintentos (Anti Doble Incremento)
- El contador `reintentos` representa el **número de intentos fallidos confirmados**.
- Al insertarse en estado `PENDIENTE`, `reintentos = 0` y `max_reintentos = 5`.
- **Prevención de doble incremento:**
  - Si un worker falla físicamente (NACK, timeout, error de red), ejecuta el DML atómico que incrementa `reintentos = reintentos + 1` condicionado a `token_lease`.
  - Si el worker cae o sufre GC extremo sin reportar nada, el *Sweeper* detecta el lease vencido (`bloqueado_hasta < now()`). El *Sweeper* ejecuta el DML de recuperación que incrementa `reintentos = reintentos + 1` y asigna un nuevo `token_lease` o lo limpia a `NULL`.
  - Si el worker antiguo despierta posteriormente, su intento de asentamiento fallará con 0 filas afectadas porque el *Sweeper* ya alteró el `token_lease`. **El intento fallido se contabiliza exactamente una vez.**

### 5.3. Algoritmo de Backoff Exponencial con Jitter
Para evitar el efecto de tormenta de peticiones (*thundering herd problem*) cuando RabbitMQ se recupera tras una caída, el tiempo de espera para el próximo intento se calcula con **Full Jitter**:

$$t_{\text{base}} = 5\,\text{segundos}, \quad t_{\text{max}} = 300\,\text{segundos}$$

$$t_{\text{backoff}} = \min\left(t_{\text{max}},\, t_{\text{base}} \times 2^{\text{reintentos}}\right)$$

$$t_{\text{jitter}} = t_{\text{backoff}} \times \left(0.75 + 0.5 \times U(0, 1)\right)$$

$$\text{proximo\_intento\_en} = \text{CURRENT\_TIMESTAMP} + \left(t_{\text{jitter}} \times \text{INTERVAL '1 second'}\right)$$

### 5.4. Límite Máximo y Transición Terminal a `FALLIDO`
Cuando `reintentos + 1 >= max_reintentos`, la misma sentencia SQL que constata el fallo realiza la transición terminal hacia `FALLIDO`:
```sql
UPDATE outbox_event
   SET estado_publicacion = CASE 
           WHEN reintentos + 1 >= max_reintentos THEN 'FALLIDO'
           ELSE 'PENDIENTE'
       END,
       token_lease        = NULL,
       reservado_por      = NULL,
       bloqueado_hasta    = NULL,
       proximo_intento_en = CASE 
           WHEN reintentos + 1 >= max_reintentos THEN NULL
           ELSE CURRENT_TIMESTAMP + (:backoffSegundos * INTERVAL '1 second')
       END,
       reintentos         = reintentos + 1,
       ultimo_error       = :errorSanitizado,
       publicado_en       = NULL
 WHERE id_evento   = :idEvento
   AND token_lease = :tokenLease
   AND estado_publicacion = 'EN_PROCESO';
```

---

## 6. Topología RabbitMQ y Dead Lettering Segregado

### 6.1. Segregación Estricta de Eventos y Prevención de Mezcla en DLQ
Para evitar que eventos de solicitudes terminen en colas de depósitos o viceversa, se segregan formalmente colas y patrones de enrutamiento:

```
Exchange Principal: scs.judicial.events (TopicExchange, Durable)
├── Binding: judicial.deposito.#  ──► Cola: scs.judicial.deposito-eventos.queue
└── Binding: judicial.solicitud.# ──► Cola: scs.judicial.solicitud-eventos.queue

Dead Letter Exchange: scs.judicial.dlx (DirectExchange, Durable)
├── Binding: judicial.deposito.dlq  ──► Cola DLQ: scs.judicial.deposito-eventos.dlq
└── Binding: judicial.solicitud.dlq ──► Cola DLQ: scs.judicial.solicitud-eventos.dlq
```

### 6.2. Configuración de Argumentos de Cola Principal y DLQ
Cada cola principal se declara reproduciblemente en Spring Boot mediante beans `@Configuration`:

#### 1. Cola de Depósitos: `scs.judicial.deposito-eventos.queue`
- `durable`: `true`
- `x-dead-letter-exchange`: `scs.judicial.dlx`
- `x-dead-letter-routing-key`: `judicial.deposito.dlq`

#### 2. Cola de Solicitudes: `scs.judicial.solicitud-eventos.queue`
- `durable`: `true`
- `x-dead-letter-exchange`: `scs.judicial.dlx`
- `x-dead-letter-routing-key`: `judicial.solicitud.dlq`

#### 3. Colas DLQ: Terminales sin Re-dead-lettering (Prevención de Ciclos)
- `scs.judicial.deposito-eventos.dlq`: `durable = true`. **Sin argumento `x-dead-letter-exchange`**.
- `scs.judicial.solicitud-eventos.dlq`: `durable = true`. **Sin argumento `x-dead-letter-exchange`**.
- **Regla anti-bucle:** Al carecer de DLX, un mensaje descartado en la DLQ no puede volver a entrar en un ciclo infinito de enrutamiento. Los mensajes en la DLQ permanecen seguros para inspección o reingreso manual por el administrador.

### 6.3. Catálogo de Routing Keys Emitidas por Judicial Service
- `judicial.deposito.registrado`
- `judicial.deposito.versionado`
- `judicial.solicitud.aprobada`

---

## 7. Formato y Contrato Versionado de Eventos

### 7.1. Estructura Canónica del Mensaje (`JudicialEventEnvelope<T>`)
Todo evento publicado hacia RabbitMQ se encapsula en una estructura JSON estandarizada y tipada:

```json
{
  "eventId": "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11",
  "eventType": "DEPOSITO_REGISTRADO",
  "eventVersion": "1.0",
  "occurredAt": "2026-11-18T21:00:00Z",
  "aggregateType": "deposito_judicial",
  "aggregateId": "100",
  "correlationId": "b1ffbc00-1c0b-4ef8-cc7d-7bb9bd380b22",
  "payload": {
    "idDeposito": 100,
    "numeroDeposito": "DEP-2024-0001",
    "monto": 1500.00,
    "moneda": "PEN",
    "estadoDeposito": "PENDIENTE_PROVEIDO"
  }
}
```

### 7.2. Principio de Minimización de Datos y Privacidad
- **Exclusión terminante:** No se incluye DNI, contraseñas, tokens JWT, cuentas bancarias personales ni datos personales innecesarios en el `payload`.
- **Compatibilidad con TASK-JUD-03:** El campo `payload` aloja fielmente el JSON que actualmente generan `DepositoService` y `SolicitudCambioService`.

---

## 8. Consumidor Idempotente de Referencia

### 8.1. Modelo de Datos para Deduplicación (`V2__create_mensaje_consumido.sql`)
Dado que `mensaje_consumido` no existe en la migración V1, se proyecta su creación mediante la migración oficial Flyway V2:

```sql
-- =============================================================================
-- V2__create_mensaje_consumido.sql
-- Tabla técnica para deduplicación idempotente transaccional de eventos consumidos
-- =============================================================================
CREATE TABLE IF NOT EXISTS mensaje_consumido (
    id_evento       UUID                     PRIMARY KEY,
    tipo_evento     VARCHAR(100)             NOT NULL,
    agregado_tipo   VARCHAR(50)              NULL,
    agregado_id     VARCHAR(100)             NULL,
    consumidor      VARCHAR(100)             NOT NULL,
    procesado_en    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_mensaje_consumido_procesado 
    ON mensaje_consumido (procesado_en);

GRANT SELECT, INSERT ON mensaje_consumido TO judicial_app;
```

### 8.2. Orden Transaccional Estricto de Consumo

```
[ RabbitMQ Delivery ]
         │
         ▼
[ Listener AMQP ] (ackMode = MANUAL, SIN @Transactional de Spring)
         │
         ├─► 1. Validar contrato del evento (envelope no nulo, eventId presente)
         │
         ├─► 2. Invocar Servicio Transaccional (@Transactional(isolation = READ_COMMITTED))
         │      │
         │      ├─► Intento de inserción:
         │      │   INSERT INTO mensaje_consumido (id_evento, tipo, consumidor)
         │      │   VALUES (:idEvento, :tipo, :consumidor)
         │      │   ON CONFLICT (id_evento) DO NOTHING;
         │      │
         │      ├─► Evaluar filas afectadas:
         │      │   ├─ Si filas == 0 (MENSAJE DUPLICADO):
         │      │   │   Log debug: "Evento ya procesado. Omitiendo efecto de negocio."
         │      │   │   COMMIT TX (vacía)
         │      │   │   Retorna RESULTADO_DUPLICADO
         │      │   │
         │      │   └─ Si filas == 1 (MENSAJE NUEVO):
         │      │       Ejecutar efecto de negocio local en la misma transacción
         │      │       COMMIT TX (persistencia de deduplicación + efecto)
         │      │       Retorna RESULTADO_PROCESADO_OK
         │      │
         │      └─ En caso de excepción de base de datos:
         │          ROLLBACK TX automático
         │          Lanza excepción hacia el listener
         │
         ├─► 3. Tras confirmación exitosa del COMMIT:
         │      channel.basicAck(deliveryTag, false);
         │
         └─► 4. Si la transacción falló o lanzó excepción:
                Log error: "Fallo en procesamiento de evento. Rechazando mensaje."
                channel.basicNack(deliveryTag, false, false); // requeue = false -> Enrutado a DLQ
```

### 8.3. Análisis de la Ventana de Caída entre Commit y ACK
¿Qué sucede si el contenedor de la aplicación se apaga o sufre un kernel panic exactamente **después** del commit en PostgreSQL pero **antes** de enviar `channel.basicAck()` a RabbitMQ?
1. La conexión TCP AMQP se cierra abruptamente.
2. RabbitMQ detecta el cierre del canal sin ACK y reencola el mensaje (`redelivered = true`).
3. Cuando la aplicación reinicia, el listener vuelve a recibir el mismo mensaje.
4. El servicio transaccional intenta ejecutar `INSERT INTO mensaje_consumido ... ON CONFLICT (id_evento) DO NOTHING`.
5. Dado que el commit previo ya persistió el `id_evento`, la sentencia produce **0 filas afectadas**.
6. El servicio detecta el duplicado, **omite re-ejecutar el efecto de negocio** y hace commit de una transacción vacía.
7. El listener emite `channel.basicAck(deliveryTag, false)`.
8. El mensaje se retira limpiamente de RabbitMQ.
9. **Conclusión:** Se garantiza total idempotencia y consistencia; el efecto de negocio se ejecuta exactamente una vez en el dominio.

---

## 9. Métricas y Observabilidad (Micrometer y Logs Estructurados)

### 9.1. Métricas con Nombres Estándar Micrometer
Se registran en el `MeterRegistry` con nombres canónicos, evitando tags de cardinalidad dinámica o ilimitada:

| Nombre de la Métrica | Tipo | Descripción | Tags Permitidos (Baja Cardinalidad) |
|---|:---:|---|---|
| `judicial.outbox.events.pending` | Gauge | Cantidad de eventos en estado `PENDIENTE` listos para envío | *Ninguno* |
| `judicial.outbox.events.in_process` | Gauge | Cantidad de eventos en estado `EN_PROCESO` con lease activo | *Ninguno* |
| `judicial.outbox.events.published.total` | Counter | Total de eventos confirmados exitosamente por RabbitMQ | `event_type` |
| `judicial.outbox.events.retrying.total` | Counter | Total de reintentos programados por fallas transitorias | `event_type`, `failure_reason` |
| `judicial.outbox.events.failed.total` | Counter | Total de eventos que alcanzaron el estado terminal `FALLIDO` | `event_type`, `failure_reason` |
| `judicial.outbox.publish.duration` | Timer | Tiempo de respuesta del broker desde el envío hasta el Confirm/Return | `status` (`ack`, `nack`, `return`, `timeout`) |
| `judicial.outbox.lease.conflicts.total` | Counter | Conteo de confirmaciones tardías descartadas por Fencing Token revocado | `worker_id` |
| `judicial.outbox.oldest.pending.seconds` | Gauge | Antigüedad en segundos del evento pendiente más antiguo en cola | *Ninguno* |

> [!IMPORTANT]
> **Prohibición de Etiquetas de Alta Cardinalidad:** Queda terminantemente prohibido utilizar `eventId`, `aggregateId`, `numeroDeposito`, DNI o `idUsuario` como etiquetas (`tags`) de métricas en Micrometer, ya que causan saturación de memoria en el colector de Prometheus.

### 9.2. Política de Logging Estructurado (MDC)
- Todos los logs de despacho incluyen en el Mapped Diagnostic Context (MDC):
  - `eventId`: UUID del outbox.
  - `eventType`: Nombre lógico del evento.
  - `workerId`: Identificador de la instancia ejecutora.
  - `attempt`: Número de reintento actual.
- **Sanitización estricta:** En ningún caso se imprimen payloads completos, DNI, datos personales o credenciales en los logs de la aplicación.

---

## 10. Matriz de Pruebas de Integración Reales y Verificación

La implementación posterior deberá validar experimentalmente los 15 escenarios exigidos por la Sección 8 contra **PostgreSQL 16 y RabbitMQ reales** en contenedores:

| # | Escenario de Prueba | Mecanismo de Inducción | Comportamiento Esperado Verificable |
|:---:|---|---|---|
| **1** | Publicación Exitosa | Flujo ordinario con broker activo y routing key válida | Evento transiciona a `PUBLICADO`, `publicado_en` no nulo, mensaje en cola de destino. |
| **2** | Evento sin Ruta Válida | Routing key no vinculada a ninguna cola (`judicial.invalido`) | `mandatory = true` dispara `ReturnCallback`, detecta `returned != null`, no marca `PUBLICADO`. |
| **3** | NACK del Broker | Simular rechazo o saturación en cola | Worker captura `confirm.isAck() == false`, programa reintento con backoff en PostgreSQL. |
| **4** | Timeout de Confirmación | Bloquear temporalmente el socket AMQP o timeout muy bajo (1 ms) | Captura `TimeoutException`, descarta lease, transiciona a `PENDIENTE` con backoff. |
| **5** | Caída de RabbitMQ | Detener contenedor RabbitMQ (`docker stop scs_rabbitmq`) | Captura `AmqpConnectException`, los eventos permanecen seguros en PostgreSQL `PENDIENTE`. |
| **6** | Recuperación de Lease Vencido | Insertar evento `EN_PROCESO` con `bloqueado_hasta = now() - 10s` | El *Sweeper* lo detecta y lo devuelve a `PENDIENTE` con `token_lease = NULL`. |
| **7** | Dos Publicadores Concurrentes | Dos hilos/workers compitiendo por 10 eventos pendientes | `FOR UPDATE SKIP LOCKED` distribuye los eventos sin colisiones ni interbloqueos. |
| **8** | Trabajador Zombie con Lease Vencido | Worker A duerme tras enviar; Sweeper reasigna lease; Worker A asienta | Sentencia SQL de Worker A afecta 0 filas; el nuevo lease se respeta íntegramente. |
| **9** | Reintentos y Límite Máximo | Inducir 5 fallos consecutivos en un evento | `reintentos` se incrementa ordenadamente (1 a 5) y transiciona atómicamente a `FALLIDO`. |
| **10**| Envío a DLQ | Consumidor rechaza con `basicNack(false, false)` tras error fatal | Mensaje es enrutado automáticamente a la cola DLQ correspondiente sin bucle. |
| **11**| Mensaje Duplicado | Enviar dos veces el mismo `eventId` al consumidor | Segundo mensaje detecta duplicado en `mensaje_consumido`, produce 0 efectos y hace ACK. |
| **12**| Consumidor Idempotente | Consumo regular de evento válido | Persiste en `mensaje_consumido` y ejecuta efecto en la misma transacción con commit. |
| **13**| Caída Consumidor antes de Commit | Provocar excepción de negocio durante el efecto | Rollback total; no se guarda en `mensaje_consumido`; no se envía ACK; mensaje preservado. |
| **14**| Caída entre Commit y ACK | Simular desconexión AMQP inmediatamente después del commit | Broker redespacha con `redelivered=true`; consumidor detecta duplicado y emite ACK limpio. |
| **15**| Reinicio y Recuperación | Detener el servicio con eventos pendientes y reanudar | Al levantar el contexto, el poller toma los eventos pendientes y completa la entrega. |

---

## 11. Riesgos Residuales y Mitigaciones

1. **Retardo en Detección de Mensajes No Enrutables (Publisher Returns):**
   - *Riesgo:* En Spring AMQP, si el callback de retorno se procesa asíncronamente con un retraso respecto al ACK, existe riesgo teórico de registrar `PUBLICADO` si no se sincroniza adecuadamente.
   - *Mitigación:* Se utilizará un `CorrelationData` especializado que sincroniza mediante un `CompletableFuture` unificado la confirmación y el retorno antes de dar por completado el paso de red.
2. **Desincronización de Relojes entre Nodos (Clock Drift):**
   - *Riesgo:* Si el reloj de la aplicación difiere del servidor PostgreSQL, el cálculo de expiración de lease (`bloqueado_hasta`) podría evaluarse erróneamente.
   - *Mitigación:* Todas las comparaciones temporales de leasing y expiración se ejecutan exclusivamente en el motor de base de datos utilizando `CURRENT_TIMESTAMP` de PostgreSQL.
3. **Crecimiento de la Tabla `outbox_event`:**
   - *Riesgo:* A largo plazo, millones de eventos en estado `PUBLICADO` podrían ralentizar el polling si no se depuran.
   - *Mitigación:* Los índices parciales `idx_outbox_polling_pendiente` filtran exclusivamente por `estado_publicacion = 'PENDIENTE'`, garantizando consultas de índice compactas y de alto rendimiento independientemente del tamaño histórico de la tabla.

---

## 12. Conclusión y Estado de Aprobación

El diseño técnico corregido resuelve exhaustivamente las observaciones de seguridad de leasing, correlación de Publisher Confirms/Returns, topología segregada de RabbitMQ, idempotencia del consumidor y observabilidad estandarizada.

El microservicio `judicial-service` cuenta con especificaciones completas, deterministas y libres de ambigüedades, quedando listo para recibir la autorización de inicio de la fase de implementación de **TASK-JUD-04**.
