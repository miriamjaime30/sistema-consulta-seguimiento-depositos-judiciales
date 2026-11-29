FROM scratch AS build
COPY dist/ /static/

FROM nginx/nginx-unprivileged:1.30-alpine3.24

LABEL org.opencontainers.image.title="SCS frontend"
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build --chown=101:101 /static/ /usr/share/nginx/html/

EXPOSE 8080
USER 101:101
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD wget --quiet --spider http://127.0.0.1:8080/ || exit 1
