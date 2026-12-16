# Requisitos — 04 Portal del beneficiario y reportes PDF

## Introducción

El beneficiario entra al portal con su cuenta y consulta **solo** sus expedientes y depósitos validados. Puede descargar un reporte PDF informativo, que no es una constancia oficial ni una orden de cobro (ADR-015).

## Glosario

- **Titularidad:** el beneficiario se identifica por el `sub` del JWT, enlazado a `beneficiario.id_usuario`.
- **Depósito acreditado:** su versión vigente proviene de una solicitud `APROBADA`.
- **Reporte informativo:** PDF con marca de agua "sin valor de constancia oficial" y hash SHA-256 de integridad.

## Requisitos

### Requisito 1: Consultar mis expedientes (RF-09, RF-10)

**Historia de usuario:** Como beneficiario, quiero ver los expedientes en los que estoy asociado, para seguir mis procesos sin ir a la sede judicial.

#### Criterios de aceptación

1. CUANDO un beneficiario llama a `GET /api/v1/mis-expedientes` ENTONCES el sistema DEBERÁ listar, paginados, solo los expedientes con asociación `ACTIVO` y autorizada para su cuenta.
2. SI pide el detalle de un expediente ajeno ENTONCES el sistema DEBERÁ responder `404` (sin revelar que existe).
3. EL sistema NO DEBERÁ aceptar identificadores de usuario enviados por el cliente; solo el `sub` del JWT.

### Requisito 2: Consultar mis depósitos (RF-14, RF-19, RF-20, RNF-14)

**Historia de usuario:** Como beneficiario, quiero ver mis depósitos y su estado, para saber cuándo puedo cobrarlos.

#### Criterios de aceptación

1. CUANDO consulta `GET /api/v1/mis-depositos` ENTONCES el sistema DEBERÁ listar solo depósitos acreditados de sus expedientes, filtrables por expediente y estado.
2. SI un depósito tiene cambios pendientes de validación ENTONCES el portal DEBERÁ mostrar la última versión aprobada, nunca la pendiente.
3. CUANDO abre un depósito ENTONCES el sistema DEBERÁ mostrar su historial de estados (`/mis-depositos/{id}/historial`).
4. EL portal DEBERÁ permitir buscar por número de expediente. *(Parcial: hoy filtra por id interno.)*

### Requisito 3: Reporte PDF informativo (RF-28..RF-31)

**Historia de usuario:** Como beneficiario, quiero descargar un PDF con mis depósitos, para tener un respaldo de consulta.

#### Criterios de aceptación

1. CUANDO solicita `GET /api/v1/mis-expedientes/{id}/reporte-pdf` o `GET /api/v1/mis-depositos/reporte-pdf` ENTONCES el sistema DEBERÁ generar un PDF con sus depósitos y estados.
2. CADA página DEBERÁ llevar la marca de agua "REPORTE INFORMATIVO SIN VALOR DE CONSTANCIA OFICIAL".
3. SI falla la marca de agua ENTONCES el sistema NO DEBERÁ devolver un PDF parcial.
4. EL sistema DEBERÁ devolver el hash SHA-256 en la cabecera `X-Report-SHA256` y registrar la descarga en `auditoria_reporte_descarga` (inmutable).
5. EL reporte DEBERÁ incluir el historial de estados de cada depósito. *(Parcial, RF-30.)*

### Requisito 4: Interfaz usable y adaptable (RNF-11, RNF-12, RNF-17)

#### Criterios de aceptación

1. EL portal DEBERÁ funcionar en computadora, tableta y móvil (diseño adaptable).
2. LOS flujos principales DEBERÁN verificarse en un navegador real (Chromium) con pruebas E2E.
3. LOS estados de carga, vacío y error DEBERÁN mostrarse con mensajes claros en español.

### Requisito 5: Constancias y notificaciones (RF-32..RF-37)

#### Criterios de aceptación

1. CUANDO el beneficiario solicita una constancia oficial ENTONCES el sistema DEBERÁ registrarla para revisión del personal. *(Pendiente.)*
2. CUANDO cambia un depósito del beneficiario ENTONCES el sistema DEBERÁ notificarle. *(Pendiente: no existe `notifications-service`.)*
