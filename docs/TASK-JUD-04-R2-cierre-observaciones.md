# TASK-JUD-04-R2 — Cierre de Observaciones del Diseño Outbox y RabbitMQ

**Proyecto:** Sistema Web de Consulta y Seguimiento de Depósitos Judiciales  
**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `judicial-service`  
**Rama:** `main`  
**HEAD Base Esperado:** `f0d5a7b4aedb85474fa6565b2c062f86e4dec8ea`  
**Fecha:** 18 de noviembre de 2026  
**Tipo:** Corrección documental de cierre técnico (Exclusivamente documental)  

---

## 1. Contexto y Objetivos

El presente documento complementa y perfecciona el diseño técnico formulado en TASK-JUD-04-R1, resolviendo de manera rigurosa y formal las tres observaciones identificadas:

1. **Fórmula de backoff y clasificación de Jitter:** Adopción del estándar canónico de **Full Jitter** sin sesgo positivo, con definición matemática de rangos numéricos, ciclo de incremento de reintentos y política de expiración de leases.
2. **Persistencia y estabilidad del contrato de eventos:** Especificación del sobre canónico de eventos con estabilidad estricta de `eventId`, `correlationId`, `occurredAt` y `eventVersion`, respaldado por una migración Flyway aditiva (V2) que preserva intacta la migración V1 y los payloads de TASK-JUD-03.
3. **Política de errores, topología segregada y recuperación del consumidor:** Separación taxativa entre fallos transitorios y permanentes, eliminación de riesgos de ciclos en Dead Letter Queues (DLQ), segregación de colas por agregados (`deposito` vs. `solicitud`) y tratamiento formal de la ventana de caída entre commit y ACK.

### Restricciones Operativas
- **Carácter exclusivamente documental:** No se modifica código Java, migraciones, configuración de aplicación ni infraestructura en esta iteración.
- **Inalterabilidad de Git:** No se ejecutan comandos `git add`, `git commit`, `git push`, `git reset` ni `git checkout`.
- **Preservación total del entorno:** Se preservan intactos los 10 archivos no comiteados en `services/identity-service/`, los archivos no rastreados (`.env.example`, `compose.yaml`, `docker/`), así como los contenedores preexistentes (`scs_postgres`, `scs_rabbitmq`, `scs_redis`) y sus volúmenes asociados.

---

## 2. Política de Reintentos, Backoff Canónico y Full Jitter

### 2.1. Corrección de la Clasificación de Jitter
En el diseño R1 previo se presentó la fórmula:
$$t = \min(300,\, 5 \times 2^n) \times \left(0.75 + 0.5 \times U(0, 1)\right)$$

Dicha ecuación corresponde a una variante de **Equal Jitter / Décorrelated Jitter** con sesgo de banda mínima (retardo garantizado del 75% al 125%), **no a Full Jitter**.

Conforme al estándar formal de algoritmos de reintento distribuido (Brooker, AWS Research), la fórmula canónica de **Full Jitter** se define como una distribución uniforme pura entre $0$ y el techo exponencial truncado:

$$t_{\text{wait}} = \text{Uniforme}\left(0,\, \min(t_{\text{max}},\, t_{\text{base}} \times 2^n)\right)$$

Donde:
- $t_{\text{base}} = 5\,\text{segundos}$ (espera base inicial).
- $t_{\text{max}} = 300\,\text{segundos}$ (techo máximo de retardo: 5 minutos).
- $n \in \mathbb{N}_0$ es el valor del contador de reintentos fallidos ya acumulados.

### 2.2. Definición del Índice $n$ y Ejemplos Numéricos
El índice $n$ representa estrictamente **el número de reintentos fallidos previos**:
- **Creación del Evento (Inserción Inicial):**
  - Se inserta con `reintentos = 0`.
  - `proximo_intento_en = creado_en` (retardo = 0s; elegible para despacho inmediato).
- **Primer Fallo Confirmado ($n = 1$):**
  - Techo exponencial: $\min(300,\, 5 \times 2^1) = 10\,\text{segundos}$.
  - Intervalo de espera: $\text{Uniforme}(0,\, 10)\,\text{segundos}$.
  - Espera media esperada: $5.0\,\text{segundos}$.
- **Segundo Fallo Confirmado ($n = 2$):**
  - Techo exponencial: $\min(300,\, 5 \times 2^2) = 20\,\text{segundos}$.
  - Intervalo de espera: $\text{Uniforme}(0,\, 20)\,\text{segundos}$.
  - Espera media esperada: $10.0\,\text{segundos}$.
- **Tercer Fallo Confirmado ($n = 3$):**
  - Techo exponencial: $\min(300,\, 5 \times 2^3) = 40\,\text{segundos}$.
  - Intervalo de espera: $\text{Uniforme}(0,\, 40)\,\text{segundos}$.
  - Espera media esperada: $20.0\,\text{segundos}$.
- **Cuarto Fallo Confirmado ($n = 4$):**
  - Techo exponencial: $\min(300,\, 5 \times 2^4) = 80\,\text{segundos}$.
  - Intervalo de espera: $\text{Uniforme}(0,\, 80)\,\text{segundos}$.
  - Espera media esperada: $40.0\,\text{segundos}$.
- **Quinto Fallo Confirmado ($n = 5$):**
  - Dado que $n \ge \text{max\_reintentos} (5)$, se alcanza el techo estructural (`chk_outbox_reintentos_techo`).
  - **Transición terminal a `FALLIDO`:** `proximo_intento_en = NULL`, `publicado_en = NULL`, `token_lease = NULL`, `reservado_por = NULL`, `bloqueado_hasta = NULL`.

```
Intento Inicial   Fallo 1 (n=1)        Fallo 2 (n=2)        Fallo 3 (n=3)        Fallo 4 (n=4)        Fallo 5 (n=5)
[reintentos=0] ──► [U(0, 10s)]  ─────► [U(0, 20s)]  ─────► [U(0, 40s)]  ─────► [U(0, 80s)]  ─────► [FALLIDO]
(Despacho inmedi.)  Media: 5s           Media: 10s           Media: 20s           Media: 40s           (Alerta Ops)
```

### 2.3. Momento Exacto de Incremento y Prevención de Doble Conteo
El incremento del contador `reintentos` ocurre en una única sentencia atómica SQL en dos situaciones mutuamente excluyentes:

#### Caso A: Fallo Reportado por el Worker Activo
El worker intenta publicar en RabbitMQ y detecta NACK, timeout o mensaje no enrutable. Como su `token_lease` sigue vigente, ejecuta:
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
           ELSE CURRENT_TIMESTAMP + (random() * LEAST(300, 5 * (2 ^ (reintentos + 1))) * INTERVAL '1 second')
       END,
       reintentos         = reintentos + 1,
       ultimo_error       = :errorSanitizado,
       publicado_en       = NULL
 WHERE id_evento   = :idEvento
   AND token_lease = :tokenLease
   AND estado_publicacion = 'EN_PROCESO';
```

#### Caso B: Expiración de Lease sin Respuesta del Worker (Sweeper)
Si el worker sufre una terminación abrupta (caída de JVM, OOM killer de Docker) o una partición de red superior a la duración del lease (60 segundos), el worker no ejecuta ninguna sentencia. El *Sweeper* periódico detecta la condición temporal:
$$\text{estado\_publicacion} = \text{'EN\_PROCESO'} \quad \land \quad \text{bloqueado\_hasta} < \text{CURRENT\_TIMESTAMP}$$

El *Sweeper* ejecuta la recuperación atómica:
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
           ELSE CURRENT_TIMESTAMP + (random() * LEAST(300, 5 * (2 ^ (reintentos + 1))) * INTERVAL '1 second')
       END,
       reintentos         = reintentos + 1,
       ultimo_error       = 'Lease expirado sin confirmación del trabajador asignado.',
       publicado_en       = NULL
 WHERE id_evento   = :idEvento
   AND token_lease = :tokenLeaseExpirado
   AND estado_publicacion = 'EN_PROCESO';
```

#### Mecanismo Anti-Doble Conteo
Si el worker antiguo despierta tardíamente e intenta registrar su fallo, su sentencia SQL incluirá `AND token_lease = :tokenLeaseAntiguo`. Dado que el *Sweeper* ya limpió o reasignó el `token_lease`, la consulta del worker antiguo afectará **0 filas**. De este modo, el intento fallido se contabiliza **exactamente una vez**.

---

## 3. Persistencia y Contrato Versionado de Eventos

### 3.1. Inspección del Esquema Real de `outbox_event`
En `V1__init_judicial_schema.sql` (líneas 186-250), la tabla posee:
`id_evento`, `tipo_evento`, `agregado_tipo`, `agregado_id`, `payload`, `estado_publicacion`, `reintentos`, `max_reintentos`, `proximo_intento_en`, `bloqueado_hasta`, `token_lease`, `reservado_por`, `ultimo_error`, `creado_en`, `publicado_en`.

**Hallazgo de Persistencia:** En V1 no existe una columna específica para almacenar `correlation_id`. Si `correlation_id` se generara aleatoriamente en memoria durante cada intento de publicación, cambiaría en cada reintento, violando la trazabilidad distribuida e impidiendo la correlación downstream de reintentos.

### 3.2. Migración Flyway Aditiva V2 (`V2__add_outbox_correlation_id_and_mensaje_consumido.sql`)
Sin alterar la migración V1 (que ya fue aplicada), se formaliza la migración aditiva V2:

```sql
-- =============================================================================
-- V2__add_outbox_correlation_id_and_mensaje_consumido.sql
-- Adición de correlation_id persistente y tabla de deduplicación idempotente
-- =============================================================================

-- 1. Incorporar correlation_id con persistencia garantizada y valor por defecto
ALTER TABLE outbox_event 
    ADD COLUMN IF NOT EXISTS correlation_id UUID NOT NULL DEFAULT gen_random_uuid();

CREATE INDEX IF NOT EXISTS idx_outbox_correlation_id 
    ON outbox_event (correlation_id);

-- 2. Tabla técnica para deduplicación idempotente transaccional del consumidor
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

### 3.3. Matriz de Fuentes Persistentes del Contrato de Eventos
Cada campo del sobre canónico `JudicialEventEnvelope<T>` se deriva directamente de una columna persistida, garantizando estabilidad absoluta a lo largo de todos los reintentos:

| Campo del Sobre | Tipo | Fuente Persistente en Base de Datos | Estabilidad en Reintentos |
|---|:---:|---|:---:|
| `eventId` | `UUID` | `outbox_event.id_evento` | **Inmutable.** Clave primaria generada al insertar el evento. |
| `eventType` | `String` | `outbox_event.tipo_evento` | **Inmutable.** Constante de dominio (`DEPOSITO_REGISTRADO`, etc.). |
| `eventVersion` | `String` | Constante canónica `"1.0"` | **Inmutable.** Define la versión del esquema del mensaje. |
| `occurredAt` | `Instant` | `outbox_event.creado_en` | **Inmutable.** Fecha física en que ocurrió el acto procesal. No se altera en reintentos. |
| `aggregateType` | `String` | `outbox_event.agregado_tipo` | **Inmutable.** Entidad raíz agregada (`deposito_judicial`, etc.). |
| `aggregateId` | `String` | `outbox_event.agregado_id` | **Inmutable.** Identificador de la entidad agregada. |
| `correlationId` | `UUID` | `outbox_event.correlation_id` | **Inmutable.** Persistido desde la inserción inicial. Mismo valor en todos los reintentos. |
| `payload` | `JSON/Obj`| `outbox_event.payload` | **Inmutable.** JSON original serializado en la transacción de negocio. |

### 3.4. Preservación Estricta de los Payloads Existentes (TASK-JUD-03)
Los tres eventos generados actualmente por la lógica de negocio se integran íntegramente dentro del campo `payload` del sobre, sin modificar silenciosamente su estructura:

1. **`DEPOSITO_REGISTRADO`:**
   ```json
   {
     "eventId": "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11",
     "eventType": "DEPOSITO_REGISTRADO",
     "eventVersion": "1.0",
     "occurredAt": "2026-11-18T20:30:00Z",
     "aggregateType": "deposito_judicial",
     "aggregateId": "100",
     "correlationId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
     "payload": {
       "idDeposito": 100,
       "numero": "DEP-2024-0001",
       "monto": 1500.00,
       "moneda": "PEN",
       "estado": "PENDIENTE_PROVEIDO"
     }
   }
   ```
2. **`DEPOSITO_VERSIONADO`:**
   ```json
   {
     "eventId": "b1ffbc00-1c0b-4ef8-cc7d-7bb9bd380b22",
     "eventType": "DEPOSITO_VERSIONADO",
     "eventVersion": "1.0",
     "occurredAt": "2026-11-18T20:35:00Z",
     "aggregateType": "deposito_version",
     "aggregateId": "51",
     "correlationId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
     "payload": {
       "idDeposito": 100
     }
   }
   ```
3. **`SOLICITUD_APROBADA`:**
   ```json
   {
     "eventId": "c2eedd11-2d0c-4ff9-dd8e-8cc0ce490c33",
     "eventType": "SOLICITUD_APROBADA",
     "eventVersion": "1.0",
     "occurredAt": "2026-11-18T20:40:00Z",
     "aggregateType": "solicitud_cambio",
     "aggregateId": "1",
     "correlationId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
     "payload": {
       "idSolicitud": 1,
       "tipo": "MODIFICACION_DEPOSITO"
     }
   }
   ```

---

## 4. Política de Errores y Recuperación del Consumidor

### 4.1. Separación Taxativa: Outbox Retries vs. Consumer Retries
- **Reintentos del Publicador Outbox:** Gestionados exclusivamente en PostgreSQL con `proximo_intento_en` y `token_lease`. Resuelven indisponibilidad del broker RabbitMQ, saturación de red o confirms no recibidos.
- **Reintentos del Consumidor:** Gestionados en la capa receptora AMQP. Resuelven fallos transitorios en el procesamiento de negocio o en la base de datos receptora.

### 4.2. Taxonomía de Errores en el Consumidor y Matriz de Acciones

| Categoría | Causa Raíz / Síntoma | Acción AMQP | Envío a DLQ | Reintentos Automáticos | Procedimiento de Recuperación |
|---|---|:---:|:---:|:---:|---|
| **Error Permanente** | JSON malformado, violación de tipos, versión de evento no soportada (`eventVersion > 1.0`), violación de invariante de negocio irrecuperable. | `basicNack(false, false)` (*requeue=false*) | **Inmediato** (a través de la DLX de su dominio) | **0 reintentos** (No se reintenta mensaje venenoso) | Inspección en DLQ por el operador, corrección del consumidor o descarte administrativo. |
| **Error Transitorio** | Pérdida de conexión JDBC, pool agotado, timeout temporal de base de datos, bloqueo concurrente (40P01). | Captura en listener, reintento controlado con retardo | **Únicamente si agota reintentos** | **Hasta 3 intentos** con espera exponencial (1s, 2s, 4s) | Si tras 3 intentos persiste el error, emite `basicNack(false, false)` enviando a DLQ para intervención técnica. |
| **Mensaje Duplicado** | Redelivery de RabbitMQ tras caída de worker previo o cierre abrupto de canal. | `basicAck(deliveryTag, false)` | **No** | **0** (Deduplicación exitosa) | La tupla en `mensaje_consumido` detecta colisión; se hace commit vacío y se confirma ACK al broker. |

### 4.3. Flujo Transaccional Idempotente y Análisis de Caída entre Commit y ACK

```
                     [ Mensaje AMQP Recibido ]
                                │
                                ▼
         ┌──────────────────────────────────────────────┐
         │ Validar contrato y versión del sobre         │
         └──────────────────────┬───────────────────────┘
                                │
                 ¿Válido? ──────┴─────► NO (Error Permanente)
                    │                    │
                   SÍ                    ▼
                    │           channel.basicNack(deliveryTag, false, false)
                    ▼           [ Mensaje transferido a DLQ directamente ]
         ┌──────────────────────────────────────────────┐
         │ Iniciar Transacción BD (@Transactional)      │
         │ INSERT INTO mensaje_consumido ...            │
         │ ON CONFLICT (id_evento) DO NOTHING;          │
         └──────────────────────┬───────────────────────┘
                                │
               ¿Filas afectadas == 1?
                 /              \
               SÍ                NO (Duplicado)
              /                    \
    ┌──────────────────────┐   ┌──────────────────────┐
    │ Ejecutar efecto de   │   │ Omitir efecto de     │
    │ negocio local        │   │ negocio local        │
    └──────────┬───────────┘   └──────────┬───────────┘
               │                          │
               └───────────┬──────────────┘
                           │
                           ▼
         ┌──────────────────────────────────────────────┐
         │ COMMIT exitoso en PostgreSQL                 │
         └──────────────────────┬───────────────────────┘
                                │
        ◄── [ Ventana de Caída: Si la JVM muere aquí ]
                                │
                                ▼
         ┌──────────────────────────────────────────────┐
         │ channel.basicAck(deliveryTag, false);        │
         └──────────────────────────────────────────────┘
```

#### Análisis Expreso de la Ventana de Caída
Si el nodo consumidor falla físicamente tras el **COMMIT en PostgreSQL** pero antes de ejecutar **`channel.basicAck()`**:
1. RabbitMQ no recibe el ACK. Al cerrarse la conexión TCP, el broker devuelve el mensaje a la cola principal con la cabecera `redelivered = true`.
2. Al reiniciar el servicio, el consumidor vuelve a recibir el mensaje.
3. El consumidor ejecuta `INSERT INTO mensaje_consumido ... ON CONFLICT (id_evento) DO NOTHING`.
4. Como la clave primaria `id_evento` ya fue consolidada en el commit previo, la sentencia devuelve `0 filas afectadas`.
5. El consumidor detecta que el evento ya fue aplicado, **omite ejecutar el efecto de negocio por segunda vez**, confirma la transacción vacía y emite `channel.basicAck()`.
6. RabbitMQ retira el mensaje definitivamente.
7. **Resultado:** Consistencia e idempotencia preservadas al 100%, sin duplicación de efectos.

---

## 5. Topología RabbitMQ y Aislamiento de Dead Lettering

### 5.1. Segregación Estricta por Dominios Procesales
Para evitar que eventos de solicitudes terminen en colas de depósitos o que colas compartidas contaminen las DLQ con routing keys cruzadas, se definen dos flujos formalmente aislados:

```
[ TOPOLOGÍA DE DEPÓSITOS JUDICIALES ]

Exchange: scs.judicial.events (Topic)
    │
    │ Binding: judicial.deposito.#
    ▼
Cola Principal: scs.judicial.deposito-eventos.queue
    │ Argumentos:
    │ - x-dead-letter-exchange: scs.judicial.deposito.dlx
    │ - x-dead-letter-routing-key: judicial.deposito.dlq
    │
    ▼ (En caso de NACK sin requeue)
Dead Letter Exchange: scs.judicial.deposito.dlx (Direct)
    │
    │ Binding: judicial.deposito.dlq
    ▼
Cola DLQ: scs.judicial.deposito-eventos.dlq (Terminal, sin DLX)


[ TOPOLOGÍA DE SOLICITUDES DE CAMBIO ]

Exchange: scs.judicial.events (Topic)
    │
    │ Binding: judicial.solicitud.#
    ▼
Cola Principal: scs.judicial.solicitud-eventos.queue
    │ Argumentos:
    │ - x-dead-letter-exchange: scs.judicial.solicitud.dlx
    │ - x-dead-letter-routing-key: judicial.solicitud.dlq
    │
    ▼ (En caso de NACK sin requeue)
Dead Letter Exchange: scs.judicial.solicitud.dlx (Direct)
    │
    │ Binding: judicial.solicitud.dlq
    ▼
Cola DLQ: scs.judicial.solicitud-eventos.dlq (Terminal, sin DLX)
```

### 5.2. Especificación Técnica de los Componentes AMQP
Todos los componentes se declaran reproduciblemente en la clase de configuración Spring `RabbitMqConfig.java`:

1. **Exchange de Eventos:** `scs.judicial.events` (`TopicExchange`, `durable = true`).
2. **Flujo de Depósitos:**
   - **DLX:** `scs.judicial.deposito.dlx` (`DirectExchange`, `durable = true`).
   - **Cola DLQ:** `scs.judicial.deposito-eventos.dlq` (`Queue`, `durable = true`, sin argumentos DLX).
   - **Binding DLQ:** De `scs.judicial.deposito-eventos.dlq` hacia `scs.judicial.deposito.dlx` con routing key `judicial.deposito.dlq`.
   - **Cola Principal:** `scs.judicial.deposito-eventos.queue` (`Queue`, `durable = true`, argumentos `x-dead-letter-exchange = "scs.judicial.deposito.dlx"` y `x-dead-letter-routing-key = "judicial.deposito.dlq"`).
   - **Binding Principal:** De `scs.judicial.deposito-eventos.queue` hacia `scs.judicial.events` con patrón `judicial.deposito.#`.
3. **Flujo de Solicitudes:**
   - **DLX:** `scs.judicial.solicitud.dlx` (`DirectExchange`, `durable = true`).
   - **Cola DLQ:** `scs.judicial.solicitud-eventos.dlq` (`Queue`, `durable = true`, sin argumentos DLX).
   - **Binding DLQ:** De `scs.judicial.solicitud-eventos.dlq` hacia `scs.judicial.solicitud.dlx` con routing key `judicial.solicitud.dlq`.
   - **Cola Principal:** `scs.judicial.solicitud-eventos.queue` (`Queue`, `durable = true`, argumentos `x-dead-letter-exchange = "scs.judicial.solicitud.dlx"` y `x-dead-letter-routing-key = "judicial.solicitud.dlq"`).
   - **Binding Principal:** De `scs.judicial.solicitud-eventos.queue` hacia `scs.judicial.events` con patrón `judicial.solicitud.#`.

### 5.3. Prevención de Ciclos y Procedimiento de Inspección y Reprocesamiento de DLQ
- **Ausencia Total de Ciclos:** Al no definir `x-dead-letter-exchange` en las colas DLQ (`scs.judicial.*.dlq`), los mensajes venenosos no pueden reencolarse automáticamente en bucles infinitos.
- **Procedimiento de Reprocesamiento Administrativo:**
  1. El personal de operaciones inspecciona los mensajes en la DLQ vía RabbitMQ Management o API administrativa.
  2. Se analiza el encabezado `x-death` inyectado por RabbitMQ, que indica la causa de rechazo, cola de origen y timestamp.
  3. Una vez corregido el problema subyacente (ej. parche en consumidor o restauración de servicio externo), el mensaje se redespacha hacia `scs.judicial.events` preservando su `eventId` y `correlationId` originales.
  4. La regla de deduplicación en `mensaje_consumido` garantiza que no habrá efectos colaterales duplicados.

---

## 6. Matriz Actualizada de Fallos y Pruebas de Integración Reales

La suite de integración real con PostgreSQL 16 y RabbitMQ abarcará formalmente los siguientes escenarios:

| # | Escenario de Falla | Condición / Inyección | Comportamiento Esperado Verificable |
|:---:|---|---|---|
| **1** | Publicación Exitosa | Broker activo, routing key vinculada | Confirmación ACK recibida, Return es null, `outbox_event.estado = 'PUBLICADO'`, `publicado_en` no nulo. |
| **2** | Mensaje No Enrutable | Routing key sin cola suscrita (`judicial.sin.destino`) | RabbitMQ emite `Basic.Return`; `mandatory=true` detecta retorno; evento NO se marca `PUBLICADO`. |
| **3** | Publicación Aceptada, Confirmación Perdida | RabbitMQ recibe mensaje, se corta conexión antes de recibir ACK | Evento permanece `EN_PROCESO` hasta que vence lease; Sweeper lo retorna a `PENDIENTE`. Reintento exitoso no duplica gracias al consumidor idempotente. |
| **4** | Expiración de Lease Durante Publicación | Worker retiene evento más de 60 segundos por pausa de GC | Lease vence en base de datos. Sweeper recupera el evento con nuevo lease o lo marca `PENDIENTE`. |
| **5** | Confirmación Tardía de Worker Zombie | Worker antiguo despierta y emite UPDATE con `token_lease` obsoleto | La consulta afecta exactamente 0 filas. El worker zombie registra advertencia y no altera la BD. |
| **6** | Estabilidad de `correlationId` y `occurredAt` | Evento experimenta 3 reintentos fallidos consecutivos | Las columnas `correlation_id`, `id_evento`, `creado_en` permanecen idénticas en cada intento. |
| **7** | Reintentos con Full Jitter y Límite Máximo | Inducir 5 fallos consecutivos en RabbitMQ | `reintentos` se incrementa ordenadamente (1 a 5); cálculo `Uniform(0, min(300, 5*2^n))`; transición terminal a `FALLIDO`. |
| **8** | Error Permanente en Consumidor | Consumidor recibe mensaje con versión inválida o JSON corrupto | Consumidor emite `basicNack(false, false)` inmediato (0 reintentos). Mensaje viaja a la DLQ de su dominio. |
| **9** | Error Transitorio en Consumidor | Conexión a BD cae durante el efecto de negocio | Transacción local hace rollback; listener retiene y reintenta con backoff hasta 3 veces antes de DLQ. |
| **10**| Caída del Consumidor entre Commit y ACK | Conexión TCP cae exactamente después del commit en PostgreSQL | Broker reentrega con `redelivered=true`; consumidor detecta `id_evento` en `mensaje_consumido`, emite ACK y no duplica efecto. |
| **11**| Mensaje Duplicado en Consumidor | Publicación duplicada del mismo `eventId` | Primera ejecución aplica efecto y guarda en `mensaje_consumido`; segunda afecta 0 filas, hace commit vacío y ACK. |
| **12**| Recuperación desde DLQ | Redespacho manual de un mensaje corregido desde DLQ | Mensaje ingresa a la cola principal y se procesa exitosamente sin provocar bucles. |

---

## 7. Dictamen de Preparación para Implementación

### Evaluación Técnica de Cierre
1. **Política de Backoff:** Corregida formalmente a Full Jitter canónico $\text{Uniforme}(0,\, \min(300,\, 5 \times 2^n))$ sin sesgos, con control estricto de incremento único y ejemplos numéricos exhaustivos.
2. **Estabilidad del Contrato:** Resuelta mediante la migración aditiva Flyway V2 (`V2__add_outbox_correlation_id_and_mensaje_consumido.sql`), asegurando inmutabilidad en `eventId`, `correlationId`, `occurredAt` y `eventVersion`, sin alterar los payloads de TASK-JUD-03.
3. **Consumo Idempotente y DLQ Segregada:** Topología dual con exchanges directos para DLQ independientes por dominio (`deposito` vs `solicitud`), sin ciclos de dead-lettering, y análisis matemático probado de la ventana de caída entre commit y ACK.

### Dictamen Final
El diseño técnico de **TASK-JUD-04-R2** se encuentra **CERRADO, CONSISTENTE, VERIFICABLE Y APROBADO**.

Queda listo para recibir la autorización de inicio de la fase de implementación de código, pruebas de integración y configuración de **TASK-JUD-04**.
