# Requisitos — 06 Despliegue en la nube, caché y calidad

## Introducción

Esta spec cubre cómo el sistema se publica en internet (Azure), cómo se mantiene rápido (caché), cómo se despliega automáticamente (CI/CD) y cómo se demuestra su calidad (pruebas E2E y de carga). Restricción del proyecto: **Azure for Students con 100 USD de crédito**, por lo que todo debe caber en una sola VM económica.

## Requisitos

### Requisito 1: Publicación con dominio y HTTPS (RNF-02, RNF-18)

**Historia de usuario:** Como docente o usuario, quiero entrar al sistema por una URL con HTTPS, para usarlo desde cualquier lugar de forma segura.

#### Criterios de aceptación

1. EL sistema DEBERÁ estar publicado en `https://scs-depositos-ayacucho.northcentralus.cloudapp.azure.com` (subdominio DNS de Azure).
2. EL proxy de borde DEBERÁ obtener y renovar automáticamente el certificado TLS (Let's Encrypt) y redirigir HTTP → HTTPS.
3. TODOS los servicios DEBERÁN ejecutarse en contenedores Docker con usuario no root y *healthcheck*.
4. LAS contraseñas y claves DEBERÁN montarse como archivos secretos, nunca en Git ni en variables de entorno.
5. EL costo mensual DEBERÁ mantenerse por debajo de ~40 USD para no agotar el crédito.

### Requisito 2: Caché (RNF-07, CAP-08)

**Historia de usuario:** Como usuario, quiero que las consultas frecuentes respondan rápido, para no esperar.

#### Criterios de aceptación

1. CUANDO se consulta un expediente por id o número ENTONCES `judicial-service` DEBERÁ responder desde Redis si está en caché (patrón Cache-Aside, TTL 10 min).
2. CUANDO se actualiza un expediente ENTONCES el sistema DEBERÁ invalidar sus entradas de caché.
3. SI Redis no está disponible ENTONCES el sistema DEBERÁ seguir respondiendo desde la base de datos (el error de caché se registra, no se propaga).
4. EL frontend DEBERÁ servir `/assets/*` con `Cache-Control: public, max-age=31536000, immutable` e `index.html` con `no-cache`.

### Requisito 3: Integración y despliegue continuos (RNF-18)

#### Criterios de aceptación

1. CUANDO se hace *push* a `main` o `deploy/vm-azure` ENTONCES la CI DEBERÁ compilar y ejecutar las pruebas de los 4 servicios y del frontend, y construir las imágenes.
2. CUANDO aparece un commit nuevo en la rama de despliegue con todos sus *checks* en verde ENTONCES la VM DEBERÁ desplegarlo automáticamente en ≤ 5 minutos.
3. SI algún *check* falla ENTONCES la VM NO DEBERÁ desplegar ese commit.
4. DOS despliegues NO DEBERÁN ejecutarse a la vez.

### Requisito 4: Pruebas E2E en navegador real (RNF-19)

#### Criterios de aceptación

1. LOS flujos de los 4 perfiles (público, beneficiario, personal judicial, validador) DEBERÁN probarse con Playwright en Chromium contra el entorno desplegado.
2. LAS pruebas DEBERÁN ser de solo lectura y leer las credenciales desde variables de entorno o *secrets* de GitHub.
3. LA suite DEBERÁ poder ejecutarse a demanda y una vez al día desde GitHub Actions.

### Requisito 5: Rendimiento y carga (RNF-06, RNF-20)

#### Criterios de aceptación

1. LAS consultas habituales DEBERÁN responder con p95 < 3 s bajo la carga de referencia.
2. EL sistema DEBERÁ probarse con k6 con distintas cantidades de usuarios virtuales contra el entorno público, con 0 % de errores.

### Requisito 6: Escalabilidad y disponibilidad (RNF-08, RNF-09, RNF-10)

#### Criterios de aceptación

1. LOS servicios de backend DEBERÁN poder ejecutarse con varias réplicas sin cambiar su lógica (sin estado en memoria).
2. SI se detiene una réplica durante la carga ENTONCES las peticiones DEBERÁN seguir atendiéndose sin errores.
3. LA base de datos DEBERÁ poder escalar con réplicas de lectura. *(Parcial: una sola instancia por costo.)*
4. LOS recursos estáticos DEBERÁN poder servirse desde una CDN. *(Parcial: sin CDN por costo.)*
5. EL sistema DEBERÁ tener copias de seguridad de la base de datos. *(Pendiente, RNF-16.)*
