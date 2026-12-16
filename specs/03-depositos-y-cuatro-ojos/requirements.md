# Requisitos — 03 Depósitos y validación de cuatro ojos

## Introducción

Un depósito judicial es dinero consignado en un expediente a favor de un beneficiario. Como la información es sensible, **ningún depósito ni cambio se publica sin que una segunda persona lo valide** (principio de cuatro ojos). El personal judicial registra solicitudes y el personal validador las aprueba, observa o rechaza.

## Glosario

- **Solicitud de cambio:** petición `ALTA_DEPOSITO`, `MODIFICACION_DEPOSITO`, `ANULACION_DEPOSITO` o `REVOCACION_ASOCIACION`, con estado `PENDIENTE` → `APROBADA` / `OBSERVADA` / `RECHAZADA`.
- **Versión de depósito:** instantánea inmutable (`deposito_version`); solo una es vigente.
- **Estado del depósito:** `PENDIENTE_PROVEIDO`, `DISPONIBLE_COBRO`, `COBRADO_TOTAL`, `OBSERVADO`, `ANULADO`.
- **Bandeja cuatro ojos:** lista de solicitudes pendientes del validador.

## Requisitos

### Requisito 1: Registrar depósitos solo mediante solicitud (RF-13, RF-15, RF-16, RF-21)

**Historia de usuario:** Como personal judicial, quiero registrar un depósito en un expediente, para que el beneficiario pueda verlo una vez validado.

#### Criterios de aceptación

1. CUANDO el personal envía una solicitud `ALTA_DEPOSITO` con número de depósito, depositante, moneda, monto (> 0), fecha de emisión y expediente ENTONCES el sistema DEBERÁ crearla en estado `PENDIENTE`.
2. SI el número de depósito ya existe o ya está en otra solicitud pendiente ENTONCES el sistema DEBERÁ responder `409`.
3. SI el expediente no existe ENTONCES el sistema DEBERÁ responder `404`/`422`.
4. EL registro directo `POST /api/v1/depositos/{id}/versiones` DEBERÁ responder `410 Gone` e indicar que se use `/api/v1/solicitudes-cambio`.

### Requisito 2: Validar con cuatro ojos (RF-22, RF-23, RF-25)

**Historia de usuario:** Como validador, quiero revisar las solicitudes de otro funcionario, para que ningún cambio se publique con una sola firma.

#### Criterios de aceptación

1. CUANDO un validador abre la bandeja ENTONCES el sistema DEBERÁ listar las solicitudes `PENDIENTE` paginadas (tamaño 1–100) y filtrables por tipo.
2. SI el validador intenta aprobar su propia solicitud ENTONCES el sistema DEBERÁ rechazarlo con `AutoaprobacionException`, y la base de datos DEBERÁ impedirlo además con `chk_solicitud_cuatro_ojos`.
3. CUANDO un validador distinto aprueba un `ALTA_DEPOSITO` ENTONCES el sistema DEBERÁ, en una sola transacción, crear el depósito (`PENDIENTE_PROVEIDO`), su versión 1 vigente, el historial, la auditoría y el evento Outbox.
4. CUANDO el validador observa una solicitud ENTONCES el sistema DEBERÁ guardar el motivo y permitir que el solicitante la subsane.
5. CUANDO el validador rechaza ENTONCES la solicitud DEBERÁ quedar `RECHAZADA` sin efectos sobre el depósito.
6. EL sistema DEBERÁ guardar quién registró (`id_usuario_registra`) y quién validó (`id_usuario_valida`) y cuándo.

### Requisito 3: Modificar depósitos con versiones inmutables (RF-17, RF-39)

**Historia de usuario:** Como personal judicial, quiero corregir datos descriptivos de un depósito, para mantenerlo al día sin perder el historial.

#### Criterios de aceptación

1. CUANDO se aprueba una `MODIFICACION_DEPOSITO` ENTONCES el sistema DEBERÁ desactivar la versión vigente y crear una nueva versión inmutable vigente.
2. SI la modificación intenta cambiar `monto`, `moneda`, `depositante`, `numeroDeposito`, `fechaEmision` o `estadoDeposito` ENTONCES el sistema DEBERÁ responder `422`.
3. LA base de datos DEBERÁ impedir editar o borrar versiones anteriores (trigger de inmutabilidad) y permitir una sola versión vigente por depósito.
4. CUANDO se consulta `GET /api/v1/depositos/{id}/versiones` ENTONCES el sistema DEBERÁ devolver todas las versiones en orden.

### Requisito 4: No publicar lo no validado (RF-19, RNF-14)

#### Criterios de aceptación

1. EL portal del beneficiario SOLO DEBERÁ mostrar depósitos cuya versión fue acreditada por una solicitud `APROBADA`.
2. UNA solicitud `ALTA_DEPOSITO` aprobada DEBERÁ estar enlazada a su depósito, y una no aprobada NO DEBERÁ tenerlo (restricción `V10`).

### Requisito 5: Historial de estados (RF-24, RF-26)

#### Criterios de aceptación

1. CADA cambio sobre un depósito DEBERÁ registrar estado anterior, estado nuevo, fecha y autor en `historial_deposito` (append-only).
2. CUANDO se aprueba una `ANULACION_DEPOSITO` ENTONCES el depósito DEBERÁ pasar a `ANULADO`. *(Pendiente: hoy la solicitud queda aprobada pero el estado no cambia.)*
