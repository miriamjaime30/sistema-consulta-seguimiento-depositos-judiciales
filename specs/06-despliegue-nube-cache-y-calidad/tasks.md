# Tareas — 06 Despliegue en la nube, caché y calidad

Leyenda: `[x]` implementado y verificado · `[ ]` pendiente.

- [x] 1. Imágenes Docker no root con *healthcheck* (`Dockerfile.backend`, `frontend/Dockerfile`)
  - _Requisitos: 1.3_
- [x] 2. Stack de demostración: `deploy/demo/compose.demo.yaml` + overlay `compose.vm-4gb.yaml`, secretos por archivo
  - _Requisitos: 1.3, 1.4_ · Verifica: `deploy/demo/tests/check_compose.py`
- [x] 3. Caddy con HTTPS automático, redirección y *rate limit* de login (`deploy/demo/caddy/Caddyfile`)
  - _Requisitos: 1.2_ · Verifica: `deploy/demo/tests/run-caddy-tests.sh`; certificado válido y `429` tras 10 logins/min en el sitio
- [x] 4. VM en Azure (B2als_v2, northcentralus), subdominio DNS y script `vm-deploy.sh`
  - _Requisitos: 1.1, 1.5_ · Verifica: sitio en línea; 9 contenedores *healthy*
- [x] 5. Caché Cache-Aside en Redis para expedientes, con invalidación y tolerancia a fallos de Redis
  - _Requisitos: 2.1–2.3_ · Verifica: `ExpedienteCacheTest` (5 pruebas); claves `scs:judicial:*` con TTL en la VM
- [x] 6. Cabeceras `Cache-Control` en `frontend/nginx.conf`
  - _Requisitos: 2.4_ · Verifica: cabeceras comprobadas en el sitio con `curl -I`
- [x] 7. CI en GitHub Actions para `main` y `deploy/vm-azure`
  - _Requisitos: 3.1_ · Verifica: `.github/workflows/ci.yml`
- [x] 8. CD por sondeo: `scs-cd.timer` cada 5 min, solo commits en verde, con `flock`
  - _Requisitos: 3.2–3.4_ · Verifica: `deploy/demo/cd/scs-cd.sh`; timer activo y `/opt/scs/.deployed_sha` actualizado
- [x] 9. Suite E2E Playwright (15 pruebas, 4 perfiles, solo lectura) y workflow `e2e.yml`
  - _Requisitos: 4.1–4.3_ · Verifica: 15/15 contra Azure
- [x] 10. Pruebas k6 contra el entorno público (`expedientes-cache.js`, `load.js`)
  - _Requisitos: 5.1, 5.2_ · Verifica: p95 31,8–37,1 ms, 0 % errores
- [x] 11. Escalado de `judicial-service` a 2 réplicas y prueba de failover bajo carga
  - _Requisitos: 6.1, 6.2_ · Verifica: 0 % errores al detener una réplica
- [ ] 12. Balanceo parejo entre réplicas (limitar reutilización de conexiones en el gateway)
- [ ] 13. Réplica de lectura de PostgreSQL o servicio gestionado (descartado por costo)
  - _Requisitos: 6.3_
- [ ] 14. CDN para recursos estáticos (descartado por costo)
  - _Requisitos: 6.4_
- [ ] 15. Copias de seguridad programadas de PostgreSQL (`pg_dump` a Azure Blob)
  - _Requisitos: 6.5_
