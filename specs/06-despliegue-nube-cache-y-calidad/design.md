# Diseño — 06 Despliegue en la nube, caché y calidad

## Arquitectura de despliegue

```mermaid
flowchart TB
    U[Navegador] -->|HTTPS 443| CAD
    subgraph Azure["Azure · VM vm-scs · Standard_B2als_v2 (2 vCPU, 4 GB) · northcentralus"]
      CAD[Caddy<br/>TLS Let's Encrypt · rate limit login] --> FE[frontend<br/>nginx-unprivileged]
      CAD -->|/api/*| GW[api-gateway]
      GW --> ID[identity-service]
      GW --> JU[judicial-service ×N]
      GW --> RE[reports-service]
      ID --> PG[(PostgreSQL 16<br/>identity_db · judicial_db · reports_db)]
      JU --> PG
      RE --> PG
      ID --> RD[(Redis 7<br/>fuerza bruta + caché)]
      JU --> RD
      JU --> MQ[(RabbitMQ)]
      MQ --> RE
      CD[systemd scs-cd.timer<br/>cada 5 min] -.->|git pull + compose up| GW
    end
    GH[GitHub<br/>ci.yml · e2e.yml] -.->|checks en verde| CD
```

## Decisiones de infraestructura

| Decisión | Alternativas evaluadas | Motivo |
|---|---|---|
| 1 VM B2als_v2 + Docker Compose (~36 USD/mes con disco e IP) | AKS, App Service por servicio, Container Apps | Con 100 USD de crédito, AKS o 5 App Services agotan el saldo en semanas. |
| Caddy como proxy de borde | nginx + certbot, Application Gateway | HTTPS automático sin costo extra; *rate limit* integrado. |
| Subdominio gratuito `*.cloudapp.azure.com` | Dominio propio | Sin costo; cumple DNS/subdominio. |
| Sin SSH abierto; gestión por `az vm run-command` | SSH con clave | Menos superficie de ataque. |
| CD por sondeo (*pull*) desde la VM | GitHub Actions con SSH a la VM | No hay que abrir SSH ni guardar llaves de la VM en GitHub. |
| Overlay `compose.vm-4gb.yaml` | — | Límites de memoria y JVM ajustados para que 9 contenedores quepan en 4 GB (+4 GB swap). |

## Caché

- **Datos (Cache-Aside):** `CacheConfig` en `judicial-service` habilita `@Cacheable` en `ExpedienteService.buscarPorId` / `buscarPorNumero` y `@CacheEvict` en `actualizar`. Redis con prefijo `scs:judicial:`, TTL `PT10M`, serialización JSON, `transactionAware` (la invalidación ocurre tras el *commit*). Un `CacheErrorHandler` registra fallos de Redis y deja continuar con la BD. Se activa con `SPRING_CACHE_TYPE=redis` (en pruebas, `simple`).
- **HTTP:** `frontend/nginx.conf` marca `/assets/*` (nombres con hash de Vite) como `immutable` por 1 año, imágenes 1 día, `index.html` `no-cache`.

## CI/CD

- `.github/workflows/ci.yml`: Maven + pruebas por servicio, Vitest + build del frontend, `docker build` de imágenes.
- `deploy/demo/cd/scs-cd.sh` (instalado por `install-cd.sh` como `scs-cd.service` + `scs-cd.timer`): consulta la API de GitHub; si el commit nuevo tiene todos los *check-runs* en `success`/`skipped`/`neutral`, ejecuta `vm-deploy.sh`; si alguno falló, guarda el SHA como rechazado. `flock` evita despliegues simultáneos.
- `.github/workflows/e2e.yml`: Playwright a demanda y diario (13:00 UTC).

## Calidad

- **E2E:** `e2e/` (Playwright 1.66, 15 pruebas en 4 archivos), `baseURL` configurable, una sola *worker*, reportes HTML y JUnit.
- **Carga:** `performance/k6/` (`smoke`, `load`, `stress`, `expedientes-cache`).
- **Escalado:** `docker compose up --scale judicial-service=2`; el gateway resuelve el nombre del servicio entre réplicas.

## Resultados medidos (16/12/2026, contra Azure)

| Prueba | Resultado |
|---|---|
| E2E Playwright | 15/15 aprobadas, antes y después del redespliegue |
| k6 expedientes (antes de la caché) | p95 32,7 ms, 0 % errores |
| k6 expedientes (con caché Redis) | p95 37,1 ms, 0 % errores (la latencia la domina la red ~18 ms; la caché descarga la BD, no cambia la latencia del cliente) |
| Failover: 2 réplicas, se detiene una durante k6 | 4 120 peticiones, 0 % errores, máx. 3,04 s |
| Observación | El reparto entre réplicas no es parejo (el gateway reutiliza conexiones) |

## Limitaciones conocidas

- Una sola VM: no hay alta disponibilidad real ante caída de la máquina.
- PostgreSQL en una instancia, sin réplicas ni copias automáticas.
- Sin CDN.
