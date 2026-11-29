# Identity Service

Microservicio de identidad, autenticación y control de acceso del **Sistema de Consulta y Seguimiento de Depósitos Judiciales** — Corte Superior de Justicia de Ayacucho.

## Responsabilidades

- Registro y administración de usuarios internos.
- Autenticación mediante JWT RS256 con claves asimétricas.
- Gestión de roles y permisos (RBAC).
- Emisión, rotación y revocación de tokens (Access Token 15 min / Refresh Token 7 días configurable).
- Protección contra fuerza bruta mediante Redis (fail-closed distribuido).
- Auditoría inmutable de eventos de seguridad.

## Stack Tecnológico

| Componente         | Tecnología                        |
|--------------------|-----------------------------------|
| Lenguaje           | Java 21 LTS                       |
| Framework          | Spring Boot 3.3.x                 |
| Seguridad          | Spring Security 6.x              |
| Persistencia       | Spring Data JPA + PostgreSQL 16   |
| Migraciones        | Flyway                            |
| Caché / Rate Limit | Redis 7 (Lettuce)                 |
| Hashing            | Argon2id (BouncyCastle)           |
| Tokens             | RS256 (Nimbus JOSE+JWT)           |
| Observabilidad     | Actuator + Micrometer Prometheus  |

## Requisitos Previos

- JDK 21+
- PostgreSQL 16+
- Redis 7+
- Docker (para desarrollo local)

## Ejecución Local

```bash
# Copiar variables de entorno
cp .env.example .env

# Ejecutar con perfil de desarrollo
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

## Configuración de Producción

El perfil `prod` requiere la variable `JWT_RSA_PRIVATE_KEY_PEM` para la clave privada RSA. Debe suministrarse como secreto desde el mecanismo seguro del entorno de despliegue; no se debe incluir su valor en archivos versionados ni en la imagen de la aplicación.

## Pruebas

```bash
# Pruebas unitarias
./mvnw test

# Pruebas de integración (requiere Docker para Testcontainers)
./mvnw verify
```

## Especificación SDD

Los requerimientos, diseño y plan de tareas se encuentran en:
- `.kiro/specs/identity-service/requirements.md`
- `.kiro/specs/identity-service/design.md`
- `.kiro/specs/identity-service/tasks.md`
