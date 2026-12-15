#!/usr/bin/env bash
# Las condiciones de check() se evalúan con eval: shellcheck no ve el uso de esas variables.
# shellcheck disable=SC2034
# Pruebas de la imagen de Caddy de la demo (módulo fijado, Caddyfile real, límite por IP, IP original,
# bloqueo de endpoints internos, cabeceras y usuario sin privilegios).
# Crea SOLO recursos propios y temporales: una red Docker "internal" (sin salida) y contenedores --rm con
# nombre único; los elimina al terminar. No usa Docker Compose ni toca otros contenedores, redes o volúmenes.
# Uso: deploy/demo/tests/run-caddy-tests.sh [imagen-existente]
#   Sin argumento: construye deploy/demo/caddy con un tag temporal PROPIO
#     (scs/caddy-ratelimit:caddy-test-<pid>, etiqueta scs.test=caddy-tests) y lo retira al terminar.
#   Con argumento: prueba esa imagen tal cual. NO la reconstruye, no la reetiqueta y no la borra; al final
#     comprueba que el tag sigue apuntando al mismo ID.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CADDY_DIR="$(cd "$HERE/../caddy" && pwd)"
RUN_ID="scs-caddy-test-$$"
NET="$RUN_ID-net"
EXPECTED_MODULE_VERSION="v0.1.1-0.20260612195517-5625512f24f6"
TEMP_TAG=''

host_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
export MSYS_NO_PATHCONV=1

cleanup() {
  docker rm -f "$RUN_ID-sut" "$RUN_ID-mock" "$RUN_ID-client-a" "$RUN_ID-client-b" >/dev/null 2>&1 || true
  docker network rm "$NET" >/dev/null 2>&1 || true
  # Solo el tag temporal creado por este script (sin -f: si otro tag comparte la imagen, solo se desetiqueta).
  if [ -n "$TEMP_TAG" ]; then docker rmi "$TEMP_TAG" >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT

failures=0
check() { # condición-como-texto mensaje
  if eval "$1"; then echo "OK    $2"; else echo "FALLO $2"; failures=$((failures + 1)); fi
}

if [ -n "${1:-}" ]; then
  IMAGE_REF="$1"
  IMAGE="$(docker image inspect --format '{{.Id}}' "$IMAGE_REF")" \
    || { echo "ERROR: la imagen $IMAGE_REF no existe (este script ya no la construye)" >&2; exit 1; }
  echo "== Imagen existente $IMAGE_REF ($IMAGE): sin reconstruir ni reetiquetar"
else
  if docker image inspect "scs/caddy-ratelimit:caddy-test-$$" >/dev/null 2>&1; then
    echo "ERROR: el tag temporal scs/caddy-ratelimit:caddy-test-$$ ya existe" >&2; exit 1
  fi
  TEMP_TAG="scs/caddy-ratelimit:caddy-test-$$"
  echo "== Construcción con tag temporal $TEMP_TAG"
  docker build -q --label scs.test=caddy-tests --label "scs.test.run=$RUN_ID" -t "$TEMP_TAG" "$(host_path "$CADDY_DIR")" >/dev/null
  IMAGE="$(docker image inspect --format '{{.Id}}' "$TEMP_TAG")"
fi

modules="$(docker run --rm --network none --entrypoint caddy "$IMAGE" list-modules)"
check 'grep -qx "http.handlers.rate_limit" <<<"$modules"' "el binario incluye http.handlers.rate_limit"
buildinfo="$(docker run --rm --network none --entrypoint caddy "$IMAGE" build-info)"
check 'grep -qE "github.com/mholt/caddy-ratelimit[[:space:]]+$EXPECTED_MODULE_VERSION" <<<"$buildinfo"' "módulo fijado en $EXPECTED_MODULE_VERSION"
check 'grep -qE "github.com/caddyserver/caddy/v2[[:space:]]+v2.11.9" <<<"$buildinfo"' "Caddy v2.11.9"
user="$(docker image inspect --format '{{.Config.User}}' "$IMAGE")"
check '[ "$user" = "10002:10002" ]' "la imagen se ejecuta como 10002:10002 (actual: $user)"

validate_out="$(docker run --rm --network none -e SCS_SITE_ADDRESS=demo.example.invalid \
  -e SCS_GATEWAY_UPSTREAM=api-gateway:8080 -e SCS_FRONTEND_UPSTREAM=frontend:8080 \
  --entrypoint caddy "$IMAGE" validate --config /etc/caddy/Caddyfile --adapter caddyfile 2>&1 || true)"
check 'grep -q "Valid configuration" <<<"$validate_out"' "caddy validate acepta el Caddyfile con un dominio"

echo "== Pruebas funcionales (red interna temporal $NET)"
docker network create --internal "$NET" >/dev/null
docker run -d --rm --name "$RUN_ID-mock" --network "$NET" --network-alias upstream \
  -v "$(host_path "$HERE/caddy-upstream-mock.Caddyfile"):/etc/caddy/Caddyfile:ro" \
  --entrypoint caddy "$IMAGE" run --config /etc/caddy/Caddyfile --adapter caddyfile >/dev/null
# Mismas restricciones que en Compose: usuario 10002, sin capacidades, no-new-privileges, raíz de solo
# lectura, y el sysctl que permite escuchar en el puerto 80 sin ser root.
docker run -d --rm --name "$RUN_ID-sut" --network "$NET" --network-alias sut \
  --cap-drop ALL --security-opt no-new-privileges:true --read-only --tmpfs /tmp --tmpfs /data:uid=10002,gid=10002 --tmpfs /config:uid=10002,gid=10002 \
  --sysctl net.ipv4.ip_unprivileged_port_start=0 \
  -e SCS_SITE_ADDRESS=:80 -e SCS_GATEWAY_UPSTREAM=upstream:9001 -e SCS_FRONTEND_UPSTREAM=upstream:9002 \
  "$IMAGE" >/dev/null

for _ in $(seq 1 30); do
  if docker exec "$RUN_ID-mock" wget -q -O /dev/null http://sut/ 2>/dev/null; then break; fi
  sleep 1
done
check '[ "$(docker inspect --format "{{.State.Running}}" "$RUN_ID-sut" 2>/dev/null)" = true ]' "Caddy en marcha con cap-drop ALL, no-new-privileges y raíz de solo lectura"
check '[ "$(docker exec "$RUN_ID-sut" id -u)" = 10002 ]' "Caddy escucha en :80 como UID 10002 sin capacidades"

# Clientes: dos contenedores de larga duración en la red, cada uno con su propia IP.
for c in a b; do
  docker run -d --rm --name "$RUN_ID-client-$c" --network "$NET" --entrypoint sleep "$IMAGE" 600 >/dev/null
done
client_a() { docker exec "$RUN_ID-client-a" sh -c "$1"; }
client_b() { docker exec "$RUN_ID-client-b" sh -c "$1"; }

CLIENT_A_SCRIPT='
ip=$(hostname -i | cut -d" " -f1); echo "IP=$ip"
st() { wget -S -O /dev/null "$@" 2>&1 | grep -m1 -oE "HTTP/1.1 [0-9]+" | cut -d" " -f2; }
echo "ROOT=$(wget -q -O - http://sut/)"
echo "API=$(wget -q -O - http://sut/api/v1/expedientes/10)"
echo "SPOOF=$(wget -q -O - --header "X-Real-IP: 203.0.113.7" --header "X-Forwarded-For: 203.0.113.8" http://sut/api/v1/expedientes/11)"
for p in /actuator /actuator/health /actuator/prometheus /.well-known/jwks.json /api/v1/actuator/health; do echo "BLOCK $p=$(st http://sut$p)"; done
wget -S -O /dev/null http://sut/ 2>&1 | sed -n "s/^ *//p" | grep -iE "^(x-robots-tag|strict-transport-security|content-security-policy-report-only|server|x-frame-options):" | sed "s/^/HDR /"
for i in $(seq 1 10); do echo "LOGIN $i=$(st --post-data={} --header "Content-Type: application/json" http://sut/api/v1/auth/login)"; done
echo "LOGIN 11=$(st --post-data={} --header "Content-Type: application/json" http://sut/api/v1/auth/login)"
# wget de busybox no muestra cabeceras de respuestas de error: el 429 se lee en bruto con nc.
printf "POST /api/v1/auth/login HTTP/1.1\r\nHost: sut\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}" | nc -w 5 sut 80 | tr -d "\r" | sed "s/^/HDR429 /"
echo "LOGIN SPOOF=$(st --post-data={} --header "X-Forwarded-For: 198.51.100.99" --header "X-Real-IP: 198.51.100.99" http://sut/api/v1/auth/login)"
for i in $(seq 1 6); do echo "RECOVERY $i=$(st --post-data={} --header "Content-Type: application/json" http://sut/api/v1/auth/password-recovery/request)"; done
'
out_a="$(client_a "$CLIENT_A_SCRIPT")"
ip_a="$(sed -n 's/^IP=//p' <<<"$out_a")"
out_b="$(client_b 'ip=$(hostname -i | cut -d" " -f1); echo "IP=$ip"; echo "LOGIN=$(wget -S -O /dev/null --post-data={} http://sut/api/v1/auth/login 2>&1 | grep -m1 -oE "HTTP/1.1 [0-9]+" | cut -d" " -f2)"; echo "REALIP=$(wget -q -O - http://sut/api/v1/x)"')"
ip_b="$(sed -n 's/^IP=//p' <<<"$out_b")"

check 'grep -qx "ROOT=frontend uri=/" <<<"$out_a"' "/ se sirve desde el frontend"
check 'grep -q "^API=gateway uri=/api/v1/expedientes/10 " <<<"$out_a"' "/api/v1 conserva el prefijo al llegar al gateway"
check 'grep -q "^API=gateway .* realip=$ip_a " <<<"$out_a"' "X-Real-IP = IP del par TCP ($ip_a)"
check 'grep -q "^SPOOF=gateway uri=/api/v1/expedientes/11 realip=$ip_a " <<<"$out_a"' "X-Real-IP falsificada por el cliente se reemplaza por la IP real"
for p in /actuator /actuator/health /actuator/prometheus /.well-known/jwks.json /api/v1/actuator/health; do
  check "grep -qx 'BLOCK $p=404' <<<\"\$out_a\"" "$p bloqueado con 404"
done
check 'grep -qi "^HDR x-robots-tag: noindex, nofollow" <<<"$out_a"' "X-Robots-Tag noindex"
check 'grep -qi "^HDR strict-transport-security:" <<<"$out_a"' "HSTS presente"
check 'grep -qi "^HDR content-security-policy-report-only:" <<<"$out_a"' "CSP en modo informe presente"
check 'grep -qi "^HDR x-frame-options: DENY" <<<"$out_a"' "X-Frame-Options DENY"
check '! grep -qi "^HDR server:" <<<"$out_a"' "sin cabecera Server"
check '[ "$(grep -c "^LOGIN [0-9]*=200$" <<<"$out_a")" = 10 ]' "10 logins por minuto permitidos desde A"
check 'grep -qx "LOGIN 11=429" <<<"$out_a"' "el undécimo login desde A recibe 429"
check 'grep -q "^HDR429 HTTP/1.1 429" <<<"$out_a" && grep -qiE "^HDR429 retry-after: [0-9]+" <<<"$out_a"' "el 429 incluye Retry-After"
check 'grep -qi "^HDR429 strict-transport-security:" <<<"$out_a" && grep -qi "^HDR429 x-robots-tag: noindex" <<<"$out_a" && grep -qi "^HDR429 content-security-policy-report-only:" <<<"$out_a"' "el 429 conserva las cabeceras de seguridad (handle_errors)"
check '! grep -qi "^HDR429 server:" <<<"$out_a"' "el 429 no expone la cabecera Server"
check 'grep -qx "LOGIN SPOOF=429" <<<"$out_a"' "falsificar X-Forwarded-For/X-Real-IP no evita el límite"
check '[ "$(grep -c "^RECOVERY [0-9]=200$" <<<"$out_a")" = 5 ] && grep -qx "RECOVERY 6=429" <<<"$out_a"' "recuperación: 5 permitidas, la sexta 429"
check '[ "$ip_a" != "$ip_b" ] && grep -qx "LOGIN=200" <<<"$out_b"' "otra IP ($ip_b) no queda afectada: el límite no es global"
check 'grep -q "realip=$ip_b " <<<"$out_b"' "X-Real-IP del cliente B = $ip_b"

if [ -n "${IMAGE_REF:-}" ]; then
  check '[ "$(docker image inspect --format "{{.Id}}" "$IMAGE_REF")" = "$IMAGE" ]' "la imagen recibida $IMAGE_REF conserva su ID (no se reetiquetó)"
fi

if [ "$failures" -eq 0 ]; then echo "RESUMEN: todas las pruebas pasaron"; else
  echo "RESUMEN: $failures fallo(s)"; printf '%s\n' "--- cliente A" "$out_a" "--- cliente B" "$out_b"; exit 1; fi
