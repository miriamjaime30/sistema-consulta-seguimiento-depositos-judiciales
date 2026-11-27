# ADR-015 — Generación de Reportes Informativos de Depósitos Judiciales en judicial-service

**Título:** ADR — Generación de Reportes Informativos de Depósitos Judiciales en `judicial-service`  
**Código:** `ADR-015` (Complementario a `ADR-014` y Decisión Técnica `DT-14`)  
**Fecha:** 27 de noviembre de 2026  
**Estado:** **APROBADO**  
**Alcance:** Arquitectura de microservicios, Bounded Contexts, Bounded Context Ownership, Consistencia de Datos, Generación de Documentos PDF  
**Contexto de Origen:** Resolución de los requerimientos `RF-28`, `RF-29`, `RF-30`, `RF-31` y armonización con `ADR-014` en la fase `FASTTRACK-04-PREIMPLEMENT-01`  

---

## 1. Contexto

El **Sistema de Consulta y Seguimiento de Depósitos Judiciales (SCS)** de la Corte Superior de Justicia de Ayacucho está organizado en microservicios desacoplados:
- `identity-service`: Autenticación, usuarios y roles (RBAC).
- `api-gateway`: Enrutamiento y políticas de seguridad perimetral.
- `judicial-service`: Dominio transaccional de expedientes, depósitos judiciales, beneficiarios y flujo four-eyes.
- `reports-service`: Trazabilidad analítica y causal del agregado `Expediente` (delimitado formalmente bajo `ADR-014`).

En el marco del **Bloque B**, el sistema debe permitir a los beneficiarios y al personal judicial la generación y descarga de **Reportes Informativos en PDF** (`RF-28` y `RF-29`):
1. Reporte consolidado de depósitos judiciales verificados y vigentes asociados a un beneficiario autenticado.
2. Reporte individual del estado y trazabilidad de un depósito judicial.

---

## 2. Problema

El documento `ADR-014` estableció una frontera arquitectónica estricta:
> *"reports-service es un servicio especializado en trazabilidad causal inmutable y analítica del agregado Expediente... No debe almacenar depósitos ni replicar lógica transaccional de depósitos a menos que se extienda formalmente mediante un nuevo contrato de eventos ECST V2.0."*

Dado que `reports-service` no consume eventos de depósitos ni tiene persistencia de depósitos judiciales en `reports_db`, surgen las siguientes interrogantes:
1. ¿Debe extenderse `reports-service` para proyectar el agregado de depósitos judiciales mediante eventos asíncronos ECST V2.0?
2. ¿Debe `reports-service` consultar a `judicial-service` síncronamente vía REST/gRPC para obtener la lista de depósitos y luego renderizar el PDF?
3. ¿O debe la generación de reportes informativos de depósitos ser una capacidad propia del bounded context de `judicial-service`?

---

## 3. Alternativas Evaluadas

### Alternativa 1: Ingesta Asíncrona Completa de Depósitos en `reports-service` (ECST V2.0)
- **Mecanismo:** Implementar eventos `DepositoRegistradoEvent`, `DepositoVersionadoEvent`, colas RabbitMQ dedicadas, tabla `read_model_deposito` en `reports_db` y proyecciones.
- **Descarte:** 
  - Alta complejidad operativa y tiempo de desarrollo incompatible con la fecha límite del proyecto (10 de diciembre de 2026).
  - Riesgo de inconsistencia eventual: una modificación o revocación recién aprobada en `judicial-service` podría tardar segundos o minutos en reflejarse en `reports-service`, pudiendo emitir un PDF con datos obsoletos o no vigentes.
  - Duplicación de datos financieros sensibles en dos bases de datos operativas.

### Alternativa 2: Delegación Síncrona Inter-Servicio (`reports-service` -> `judicial-service`)
- **Mecanismo:** El cliente solicita el PDF a `reports-service`, este hace una llamada REST/gRPC síncrona a `judicial-service` para traer los depósitos vigentes y luego renderiza el PDF.
- **Descarte:**
  - Acoplamiento temporal y fragilidad de red inter-servicio.
  - Multiplica la latencia y los puntos de falla.
  - Si `reports-service` no aporta valor agregado analítico sobre los depósitos (más allá de llamar a otro servicio para pedirle los datos), se convierte en un antipatrón de intermediación innecesaria (*Pass-Through Anti-pattern*).

### Alternativa 3: Generación Directa en `judicial-service` (SELECCIONADA)
- **Mecanismo:** `judicial-service` expone directamente los endpoints de generación de reportes informativos de depósitos (`/api/v1/mis-depositos/reporte-pdf` y `/api/v1/mis-expedientes/{id}/reporte-pdf`), renderizando el PDF en memoria mediante una librería liviana (`OpenPDF`).

---

## 4. Justificación y Análisis de Dimensiones Críticas

La elección de la **Alternativa 3** se fundamenta en las siguientes dimensiones:

### 4.1. Consistencia Inmediata y Verdad de Dominio (ACID)
- `judicial-service` es el único dueño y custodio de la verdad transaccional de depósitos (`deposito_version`, `asociacion_deposito_beneficiario`, solicitudes four-eyes).
- La consulta que extrae los datos para el PDF se ejecuta bajo aislamiento de lectura (`READ COMMITTED`), garantizando que el reporte refleje con total fidelidad la versión vigente autorizada en el milisegundo exacto de la petición, sin desfaces por eventual consistency.

### 4.2. Aislamiento y Responsabilidades del Bounded Context
- Mantener la generación de reportes de depósitos en `judicial-service` preserva la delimitación de `reports-service` acordada en `ADR-014` (especializado en auditoría causal de expedientes).
- No se expone información procedimental o de deliberación interna four-eyes fuera del bounded context judicial.

### 4.3. Carga, Conexiones de Base de Datos y Consumo de Recursos
- **Aislamiento de transacciones:** Para evitar que la generación de PDF retenga conexiones del pool HikariCP:
  1. La consulta de datos se ejecuta en una transacción de solo lectura ultrarrápida (`@Transactional(readOnly = true)`), que lee los depósitos autorizados y se cierra inmediatamente.
  2. El renderizado del documento PDF (construcción de tablas, marcas de agua, cálculo de SHA-256) se ejecuta **fuera** de la transacción de base de datos, en memoria RAM (`ByteArrayOutputStream`).
  3. No se bloquean tablas ni se agotan conexiones del pool durante el renderizado visual.
- **Volumen de memoria controlado:** El reporte del beneficiario abarca un conjunto acotado de depósitos verificados (típicamente entre 1 y 20 registros por expediente), con un consumo en memoria inferior a 2 MB por documento, recolectable de inmediato por el Garbage Collector de Java 21.

### 4.4. Escalamiento y Disponibilidad
- `judicial-service` es completamente stateless en cuanto a procesamiento.
- El cómputo CPU/RAM para renderizado de PDF escala horizontalmente añadiendo réplicas del contenedor de `judicial-service` detrás de `api-gateway`.

---

## 5. Reglas Vinculantes de Implementación

Para asegurar el cumplimiento de las restricciones del proyecto:

1. **Filtro Estricto de Depósitos Autorizados y Publicados:**
   El PDF incluirá **únicamente** depósitos que cumplan el criterio de publicación validada:
   - Asociados activamente al beneficiario autenticado (`Beneficiario.idUsuario = sub(JWT)`).
   - Versión con `es_vigente = TRUE`.
   - Evidencia verificable: `fechaUltimaVerificacion != null` O solicitud `ALTA_DEPOSITO`/`MODIFICACION_DEPOSITO` en estado `APROBADA` vinculada unívocamente a dicha versión vigente.
   - Depósitos en borrador, en trámite four-eyes pendiente u observados quedan **estrictamente excluidos**.

2. **Inmutabilidad Financiera Original (Banco de la Nación):**
   Los campos `numeroDeposito`, `monto`, `moneda` y `depositante` deben renderizarse exactamente como fueron registrados de la fuente bancaria, con dos decimales en formato `BigDecimal`, sin transformaciones ni aproximaciones.

3. **Carácter Informativo e Integridad Técnica SHA-256:**
   - Todo PDF debe llevar impresa la marca de agua indeleble en diagonal:
     `"REPORTE INFORMATIVO — SIN VALOR DE CONSTANCIA OFICIAL — NO AUTORIZA COBRO NI ENDOSO"`
   - El pie de página incluirá el hash SHA-256 del manifiesto de datos del reporte y en la cabecera HTTP `X-Report-SHA256` se entregará el hash de los bytes definitivos del PDF.
   - Se incluye la leyenda expresa:
     `"Integridad técnica garantizada por Hash SHA-256. Este documento es un reporte informativo emitido por el sistema informático; no constituye constancia oficial ni firma digital institucional."`

4. **Auditoría de Descarga:**
   Cada generación y descarga de reporte registrará en la base de datos `judicial_db` una entrada en `auditoria_reporte_descarga` con: usuario solicitante, fecha/hora UTC, hash SHA-256 de los bytes del PDF, resultado y ámbito consultado.

---

## 6. Estado y Vigencia

- **Estado:** APROBADO para su aplicación en `TASK-GLOBAL-RELEASE-FASTTRACK-04-IMPLEMENT-01A`.
- **Compatibilidad:** Plenamente armónico y complementario con `ADR-014` y `DT-14`.
