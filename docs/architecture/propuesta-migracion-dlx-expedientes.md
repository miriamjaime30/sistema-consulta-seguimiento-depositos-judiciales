# Propuesta: tipo del DLX de expedientes (`scs.judicial.expediente.dlx`)

**Estado:** PROPUESTA, pendiente de decisión. **No** cambia código ni configuración del broker.
**Origen:** auditoría de `TASK-62K-rewrite` frente a `main` (`aaf2f43`), 14/12/2026.

## 1. Inconsistencia observada en `main`

Dos servicios declaran el mismo exchange durable con **tipos distintos**:

| Servicio | Declaración | Tipo |
|---|---|---|
| `judicial-service` | `RabbitMqConfig.dlxExpedientes()` (`JudicialEventRouting.DLX_EXPEDIENTES`) | `direct` |
| `reports-service` | `RabbitMqConfiguration.judicialDlqExchange()` (`app.rabbitmq.dlx`, por defecto el mismo nombre) | `topic` |

El resto de la topología compartida es coherente:

- La cola `scs.judicial.expediente-eventos.queue` se declara en ambos servicios con los mismos argumentos (`x-dead-letter-exchange = scs.judicial.expediente.dlx`, `x-dead-letter-routing-key = judicial.expediente.dlq`).
- La DLQ `scs.judicial.expediente-eventos.dlq` se enlaza al DLX con la clave exacta `judicial.expediente.dlq` en ambos servicios. Con una clave literal, `direct` y `topic` enrutan igual: la divergencia no cambia el enrutamiento, solo la **declaración**.
- La cola principal se enlaza a `scs.judicial.events` con `judicial.expediente.#` (judicial) y `judicial.expediente.*` (reports). Los enlaces son acumulativos y no producen error; el de reports es redundante para claves de dos niveles.

## 2. Efecto

RabbitMQ rechaza volver a declarar un exchange existente con otro tipo (`406 PRECONDITION_FAILED`, cierre del canal). En un broker compartido, el servicio que declara **en segundo lugar** falla al declarar su topología. Cuál falla depende del orden de arranque y del estado previo del broker.

La CI no lo detecta: cada prueba de integración usa un broker efímero propio.

**No verificado:** el tipo con el que existe hoy el exchange en los brokers ya desplegados. Comprobarlo requiere consultar el broker, lo que queda fuera de esta tarea.

## 3. Propuesta

**Decisión recomendada:** `judicial-service`, que produce los eventos y declara todos los DLX (`deposito`, `solicitud` y `expediente`) como `direct`, es el propietario del tipo. `reports-service` se alinea con `direct`. La alternativa equivalente es que `reports-service` deje de declarar el exchange y solo lo referencie por nombre.

### Migración compatible con brokers existentes

1. **Diagnóstico de solo lectura** (lo hace un operador con acceso): `rabbitmqctl list_exchanges name type | grep expediente.dlx` y `rabbitmqctl list_queues name messages | grep expediente-eventos.dlq`.
2. **Si el exchange existe como `direct`, o no existe:** basta desplegar `reports-service` alineado. Desaparece el `406` y no hay que tocar el broker.
3. **Si existe como `topic`:**
   1. Ventana de mantenimiento con los consumidores de `reports-service` detenidos y el publicador del outbox de `judicial-service` pausado. Sin esa pausa, un mensaje rechazado mientras falta el exchange se descarta.
   2. Verificar el contenido de la DLQ. Los mensajes están en la **cola**, no en el exchange, y sobreviven al paso siguiente.
   3. Borrar solo el exchange `scs.judicial.expediente.dlx`. `rabbitmqctl` no ofrece `delete_exchange`: se usa `rabbitmqadmin` (sintaxis clásica: `rabbitmqadmin --vhost=<vhost> delete exchange name=scs.judicial.expediente.dlx`; la versión 2 de la herramienta usa `rabbitmqadmin --vhost <vhost> delete exchange --name scs.judicial.expediente.dlx`; comprobar con `rabbitmqadmin --help` la versión instalada) o la API HTTP de gestión, `DELETE /api/exchanges/<vhost codificado>/scs.judicial.expediente.dlx` (el vhost predeterminado `/` se escribe `%2F`). Sus enlaces desaparecen; las colas no.
   4. Desplegar primero `judicial-service` (vuelve a declararlo como `direct` y lo enlaza) y después `reports-service` alineado.
   5. Comprobar el enlace de la DLQ (`rabbitmqctl list_bindings`) y que la DLQ conserva sus mensajes.
4. **Reversión:** repetir el paso 3 con el tipo anterior. No hay pérdida de datos si se mantiene la pausa.

### Pruebas previstas para el cambio

- Prueba unitaria de configuración en `reports-service` que fije el tipo `direct` del DLX.
- Prueba de integración (en CI) que declare la topología de **ambos** servicios contra el mismo broker efímero y verifique que no hay `406`.
- Revisar aparte la clave `judicial.expediente.*` frente a `judicial.expediente.#`: alinearla no es necesario para corregir el `406`.

## 4. Alcance

Fuera de esta propuesta: cambiar el código de `reports-service`, el broker, `compose` o las variables de entorno. Se hará en una tarea separada y autorizada.
