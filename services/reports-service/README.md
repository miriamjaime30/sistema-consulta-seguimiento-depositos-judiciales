# Reports Service — Sistema Web de Consulta y Seguimiento de Depósitos Judiciales

**Institución:** Corte Superior de Justicia de Ayacucho  
**Microservicio:** `reports-service`  
**Puerto Asignado:** `8083`  
**Estado:** Andamiaje inicial delimitado (TASK-JUD-06-E-01)  

---

## 1. Propósito

El microservicio `reports-service` tiene como objetivo la consolidación de proyecciones analíticas, agregaciones estadísticas y generación de reportes operacionales sobre los expedientes y depósitos judiciales de la Corte Superior de Justicia de Ayacucho, consumiendo eventos bajo el patrón *Event-Carried State Transfer* (ECST V2).

---

## 2. Alcance de la Fase TASK-JUD-06-E-01

Esta primera fase constructiva comprende estrictamente el andamiaje estructural inicial del servicio:

- **Implementado y Probado:**
  - Microservicio Maven independiente en Java 21 con Spring Boot 3.3.6.
  - Endpoints de observabilidad básica `/actuator/health` en puerto 8083.
  - Modelos inmutables de contratos ECST V2 (`JudicialEventEnvelope`, `ExpedienteEventPayload`).
  - Defensas de rango del consumidor para límites numéricos seguros IEEE-754 ($[1, 9007199254740991]$).
  - Canonización determinista RFC 8785 (JCS) con verificación matemática de los vectores canónicos (656 y 619 bytes).
  - Pruebas unitarias aisladas sin dependencias de infraestructura externa.

- **Expresamente No Autorizado y Pendiente para Fases Posteriores:**
  - **Sin conexión funcional ni persistencia a PostgreSQL:** No existen entidades JPA, conexión a base de datos ni migraciones Flyway V1 en esta fase.
  - **Sin consumo activo de RabbitMQ:** El listener AMQP permanece desactivado por defecto (`app.rabbitmq.listener.enabled: false`). Los 14 mensajes protegidos en `scs.judicial.expediente-eventos.queue` se mantienen íntegros y no consumidos.
  - **Sin APIs de consulta pública:** No se exponen endpoints de reportes hasta que las proyecciones y el cutover estén implementados.

---

## 3. Estructura de Paquetes

```
pe.gob.pj.ayacucho.reports
├── ReportsServiceApplication.java
├── config
│   └── JacksonConfig.java
├── domain
├── dto
│   ├── ExpedienteEventPayload.java
│   └── JudicialEventEnvelope.java
└── infrastructure
    └── canonical
        ├── CanonicalizationResult.java
        └── Rfc8785Canonicalizer.java
```

---

## 4. Instrucciones de Compilación y Ejecución

### Compilación y Ejecución de Pruebas Unitarias
```bash
cd services/reports-service
./mvnw clean test
```

### Ejecución Local Aislada (Puerto 8083)
```bash
cd services/reports-service
./mvnw spring-boot:run
```

### Verificación de Health Check
```bash
curl http://localhost:8083/actuator/health
# Respuesta esperada: {"status":"UP"}
```
