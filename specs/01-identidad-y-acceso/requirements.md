# Requisitos — 01 Identidad y acceso

## Introducción

Esta spec define cómo los usuarios (personal judicial, validadores, administradores y beneficiarios) se autentican y qué pueden hacer según su rol. Toda petición entra por el `api-gateway`, que valida el token emitido por `identity-service`. Es la base de seguridad del resto de módulos.

## Glosario

- **Access token:** JWT firmado con RS256, vigencia 15 minutos.
- **Refresh token:** token opaco rotativo, vigencia 7 días; su reutilización se considera compromiso.
- **JWKS:** conjunto de claves públicas publicado en `/.well-known/jwks.json` para validar los JWT.
- **Rol:** `ADMINISTRADOR`, `PERSONAL_JUDICIAL`, `PERSONAL_VALIDADOR`, `BENEFICIARIO`.
- **Authority (permiso):** p. ej. `DEPOSITO_REGISTRAR`, `DEPOSITO_VALIDAR`, `USUARIO_CREAR`, `REPORTE_CONSULTAR`.

## Requisitos

### Requisito 1: Inicio y cierre de sesión (RF-01, RNF-01)

**Historia de usuario:** Como usuario del sistema, quiero iniciar y cerrar sesión de forma segura, para acceder solo a las funciones que me corresponden.

#### Criterios de aceptación

1. CUANDO un usuario envía usuario y contraseña válidos a `POST /api/v1/auth/login` ENTONCES el sistema DEBERÁ responder `200` con un access token RS256 (15 min) y un refresh token (7 días).
2. CUANDO las credenciales son inválidas ENTONCES el sistema DEBERÁ responder `401` sin indicar si falló el usuario o la contraseña.
3. CUANDO un cliente presenta un refresh token vigente en `POST /api/v1/auth/refresh` ENTONCES el sistema DEBERÁ emitir un par nuevo e invalidar el anterior (rotación).
4. SI un refresh token ya rotado se vuelve a usar ENTONCES el sistema DEBERÁ revocar todas las sesiones activas del usuario.
5. CUANDO un usuario autenticado llama a `POST /api/v1/auth/logout` ENTONCES el sistema DEBERÁ revocar su refresh token.
6. EL sistema DEBERÁ almacenar las contraseñas con Argon2id y nunca registrarlas en logs ni auditoría.

### Requisito 2: Protección contra fuerza bruta (RF-01, RNF-01)

**Historia de usuario:** Como administrador, quiero que las cuentas se bloqueen ante intentos repetidos, para evitar ataques de adivinación de contraseñas.

#### Criterios de aceptación

1. CUANDO una cuenta acumula 5 intentos fallidos ENTONCES el sistema DEBERÁ bloquearla temporalmente 30 minutos y responder `423`/`429`.
2. EL contador de intentos DEBERÁ residir en Redis para ser compartido entre instancias.
3. EN el entorno público, el proxy de borde DEBERÁ limitar `POST /api/v1/auth/login` a 10 peticiones por minuto por IP.

### Requisito 3: Recuperación de credenciales (RF-04)

**Historia de usuario:** Como usuario que olvidó su contraseña, quiero restablecerla con un enlace temporal, para recuperar el acceso sin intervención manual.

#### Criterios de aceptación

1. CUANDO se solicita recuperación ENTONCES el sistema DEBERÁ generar un token efímero de 15 minutos y responder igual exista o no la cuenta.
2. EL sistema DEBERÁ limitar las solicitudes a 5 por IP y 3 por correo en la ventana configurada.
3. CUANDO el token es válido y no expiró ENTONCES el sistema DEBERÁ permitir fijar una nueva contraseña una sola vez.

### Requisito 4: Gestión de cuentas y roles (RF-02, RF-03)

**Historia de usuario:** Como administrador, quiero crear, modificar, activar/desactivar cuentas y asignar roles, para controlar quién opera el sistema.

#### Criterios de aceptación

1. CUANDO un usuario con `USUARIO_CREAR` envía `POST /api/v1/users` válido ENTONCES el sistema DEBERÁ responder `201`.
2. SI el nombre de usuario o correo ya existe (sin distinguir mayúsculas) ENTONCES el sistema DEBERÁ responder `409`.
3. CUANDO un administrador llama a `PUT /api/v1/users/{id}/roles` ENTONCES el sistema DEBERÁ reemplazar los roles del usuario.
4. SI quien asigna roles no es `ADMINISTRADOR` ENTONCES el sistema DEBERÁ responder `403`.

### Requisito 5: Control de acceso por rol en todo el sistema (RF-05, RNF-03, RNF-04)

**Historia de usuario:** Como responsable de seguridad, quiero que cada endpoint y cada pantalla verifique el rol, para que nadie vea ni modifique datos ajenos.

#### Criterios de aceptación

1. EL `api-gateway` DEBERÁ rechazar con `401` toda ruta protegida sin JWT válido (firma verificada contra JWKS).
2. EL `api-gateway` DEBERÁ eliminar las cabeceras de identidad enviadas por el cliente (`X-User*`, `X-Roles`, `X-Authorities`, `X-Forwarded-User`).
3. CADA microservicio DEBERÁ revalidar el JWT y aplicar `@PreAuthorize` por authority.
4. EL frontend DEBERÁ ocultar rutas y menús no permitidos para el rol (`ProtectedRoute`).
5. `/actuator/**` (salvo `health`) DEBERÁ exigir `ROLE_ADMINISTRADOR`.

### Requisito 6: Auditoría de identidad (RF-38, RF-40, RNF-05)

**Historia de usuario:** Como administrador, quiero consultar quién inició sesión, falló o cambió cuentas, para investigar incidentes.

#### Criterios de aceptación

1. EL sistema DEBERÁ registrar `LOGIN_EXITOSO`, `LOGIN_FALLIDO`, `LOGOUT_EXITOSO` y cambios de cuentas en `auditoria_identity`.
2. LA tabla de auditoría DEBERÁ ser inmutable (sin `UPDATE`, `DELETE` ni `TRUNCATE`).
3. CUANDO un usuario con `AUDITORIA_IDENTITY_CONSULTAR` llama a `GET /api/v1/audit/events` ENTONCES el sistema DEBERÁ devolver los eventos paginados.
