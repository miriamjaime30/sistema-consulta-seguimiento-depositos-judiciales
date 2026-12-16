FROM scratch AS build
COPY dist/ /static/

# Imagen base fijada por digest del índice multiplataforma (etiqueta 1.30-alpine3.24, verificado 2026-12-15).
# linux/amd64 -> sha256:71d2ce6de87c7c4ead9f956db54d6002bf9eb4c60041ad49e4dc7c6fc659a2bc (USER 101).
# Para actualizar: docker buildx imagetools inspect nginx/nginx-unprivileged:1.30-alpine3.24 (ver README).
FROM nginx/nginx-unprivileged:1.30-alpine3.24@sha256:4d4a6da0f8f556d28219a23cf9560936a6c340575989adb5446e56847bf74829

LABEL org.opencontainers.image.title="SCS frontend"
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build --chown=101:101 /static/ /usr/share/nginx/html/

EXPOSE 8080
USER 101:101
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD wget --quiet --spider http://127.0.0.1:8080/ || exit 1
