# syntax=docker/dockerfile:1
# ═══════════════════════════════════════════════════════════════════
# Caddy de la demo pública con limitación de peticiones por IP
# ═══════════════════════════════════════════════════════════════════
# Módulo de terceros (no oficial del proyecto Caddy, Apache-2.0):
#   github.com/mholt/caddy-ratelimit, fijado por commit (no hay etiqueta reciente;
#   la única es v0.1.0 de 2024). Pseudoversión Go correspondiente:
#   v0.1.1-0.20260612195517-5625512f24f6
# Imágenes base fijadas por digest (índice multiarquitectura).
# Se construye fuera de la VM; la VM solo ejecuta la imagen resultante.
#   docker build -t scs/caddy-ratelimit:<sha> deploy/demo/caddy
# ═══════════════════════════════════════════════════════════════════
ARG CADDY_BUILDER_IMAGE=caddy:2.11.9-builder-alpine@sha256:9b3b78b3c3217d80a9c3b1ed0bef225f88a08b13b6ab49d2acb9c25236ce2d8b
ARG CADDY_IMAGE=caddy:2.11.9-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0

FROM ${CADDY_BUILDER_IMAGE} AS builder
ARG CADDY_VERSION=v2.11.9
ARG RATELIMIT_MODULE=github.com/mholt/caddy-ratelimit@5625512f24f6f59d6f64fb3aafe5eecff0b286db
# XCADDY_SETCAP=0: la imagen builder activa setcap por defecto; un binario con capacidades de archivo
# no puede ejecutarse con no-new-privileges ("exec ... operation not permitted").
RUN XCADDY_SETCAP=0 xcaddy build "${CADDY_VERSION}" --with "${RATELIMIT_MODULE}" --output /usr/bin/caddy \
 && /usr/bin/caddy list-modules | grep -qx 'http.handlers.rate_limit'

FROM ${CADDY_IMAGE}
COPY --from=builder /usr/bin/caddy /usr/bin/caddy
COPY Caddyfile /etc/caddy/Caddyfile
# Usuario sin privilegios. Para escuchar en 80/443 sin capacidades se usa, en Compose, el sysctl
# con espacio de nombres net.ipv4.ip_unprivileged_port_start=0 (compatible con no-new-privileges).
RUN [ -z "$(getcap /usr/bin/caddy)" ] \
 && addgroup -S -g 10002 caddy \
 && adduser -S -D -H -u 10002 -G caddy -s /sbin/nologin caddy \
 && mkdir -p /data/caddy /config/caddy \
 && chown -R 10002:10002 /data /config
USER 10002:10002
LABEL org.opencontainers.image.title="scs-caddy-ratelimit" \
      org.opencontainers.image.description="Caddy 2.11.9 + github.com/mholt/caddy-ratelimit@5625512f24f6 para la demo académica SCS"
