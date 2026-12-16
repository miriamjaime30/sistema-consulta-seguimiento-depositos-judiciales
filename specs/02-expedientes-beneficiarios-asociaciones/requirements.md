# Requisitos — 02 Expedientes, beneficiarios y asociaciones

## Introducción

El personal judicial registra expedientes y beneficiarios, y los asocia entre sí. Una asociación activa es lo que permite al beneficiario ver ese expediente en su portal. Revocar una asociación es delicado (corta el acceso del beneficiario), por eso exige validación de cuatro ojos.

## Glosario

- **Expediente:** proceso judicial identificado por un número con formato `NNNNN-AAAA-N-DDDD-JR-EE-NN` (p. ej. `00125-2025-0-0501-JR-FA-01`).
- **Beneficiario:** persona con DNI de 8 dígitos que puede cobrar depósitos.
- **Asociación:** relación beneficiario–expediente con estado `ACTIVO`, `INACTIVO` o `REVOCADO`.
- **Vinculación de usuario:** enlace entre un beneficiario y su cuenta `BENEFICIARIO` de `identity-service`.

## Requisitos

### Requisito 1: Registrar y modificar expedientes (RF-11, RF-12)

**Historia de usuario:** Como personal judicial, quiero registrar y actualizar expedientes, para asociarles beneficiarios y depósitos.

#### Criterios de aceptación

1. CUANDO el personal envía un expediente válido (año, distrito judicial, tipo de órgano, especialidad, número de juzgado) ENTONCES el sistema DEBERÁ crearlo y responder `201`.
2. SI el número de expediente ya existe ENTONCES el sistema DEBERÁ responder `409`.
3. SI el número no respeta el formato judicial o no coincide con sus componentes ENTONCES el sistema DEBERÁ responder `400`.
4. CUANDO se actualiza un expediente ENTONCES el sistema DEBERÁ incrementar su `version_agregado` y publicar el evento `EXPEDIENTE_ACTUALIZADO`.
5. CUANDO se consulta un expediente por id o por número ENTONCES el sistema DEBERÁ responder en menos de 3 s bajo la carga de referencia, apoyándose en caché (ver spec 06).

### Requisito 2: Registrar beneficiarios (RF-06, RF-07)

**Historia de usuario:** Como personal judicial, quiero registrar beneficiarios, para poder asociarlos a expedientes.

#### Criterios de aceptación

1. CUANDO se registra un beneficiario con DNI de 8 dígitos y nombres ENTONCES el sistema DEBERÁ crearlo.
2. SI el DNI ya está registrado ENTONCES el sistema DEBERÁ responder `409`.
3. EL sistema NO DEBERÁ escribir el DNI en logs ni en la auditoría.
4. CUANDO el personal solicita actualizar los datos personales de un beneficiario ENTONCES el sistema DEBERÁ guardarlos con auditoría. *(Pendiente, RF-07.)*

### Requisito 3: Vincular beneficiario con su cuenta de usuario

**Historia de usuario:** Como personal autorizado, quiero vincular un beneficiario con su cuenta, para que pueda entrar al portal.

#### Criterios de aceptación

1. CUANDO un usuario con `BENEFICIARIO_VINCULAR_USUARIO` vincula una cuenta ENTONCES el sistema DEBERÁ verificar en `identity-service` que la cuenta es elegible (rol `BENEFICIARIO`, activa).
2. SI la cuenta ya está vinculada a otro beneficiario ENTONCES el sistema DEBERÁ responder `409`.
3. EL sistema DEBERÁ permitir corregir o desvincular la vinculación, dejando auditoría.

### Requisito 4: Asociar beneficiarios a expedientes (RF-08)

**Historia de usuario:** Como personal judicial, quiero asociar un beneficiario a un expediente, para que vea sus depósitos.

#### Criterios de aceptación

1. CUANDO se crea una asociación ENTONCES el sistema DEBERÁ guardarla en estado `ACTIVO` con fecha de inicio.
2. SI ya existe una asociación `ACTIVO` para el mismo par beneficiario–expediente ENTONCES el sistema DEBERÁ responder `409` (validación en aplicación y en índice parcial único).
3. CUANDO el personal desvincula una asociación ENTONCES el sistema DEBERÁ pasarla a `INACTIVO`.

### Requisito 5: Revocar asociaciones con cuatro ojos

**Historia de usuario:** Como validador, quiero aprobar o rechazar la revocación de una asociación, para que una sola persona no pueda cortar el acceso de un beneficiario.

#### Criterios de aceptación

1. CUANDO el personal solicita revocar una asociación ENTONCES el sistema DEBERÁ crear una solicitud `REVOCACION_ASOCIACION` en estado `PENDIENTE`.
2. SI el validador es el mismo usuario que registró la solicitud ENTONCES el sistema DEBERÁ rechazar la acción (`AutoaprobacionException`, respaldado por `CHECK` en la base de datos).
3. CUANDO un validador distinto aprueba ENTONCES el sistema DEBERÁ pasar la asociación a `REVOCADO` y el beneficiario DEBERÁ dejar de ver el expediente.
4. CUANDO el validador observa la solicitud ENTONCES el solicitante DEBERÁ poder subsanarla.
5. SI dos validadores aprueban a la vez ENTONCES solo uno DEBERÁ tener efecto y el reintento DEBERÁ ser idempotente.

### Requisito 6: Auditoría del dominio judicial (RF-38, RNF-05)

#### Criterios de aceptación

1. CADA alta o cambio de expediente, beneficiario y asociación DEBERÁ registrarse en `auditoria_judicial` con el `sub` del JWT como autor.
2. `auditoria_judicial` DEBERÁ ser append-only (trigger de inmutabilidad).
