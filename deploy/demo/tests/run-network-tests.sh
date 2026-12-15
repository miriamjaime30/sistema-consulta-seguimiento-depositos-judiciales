#!/usr/bin/env bash
# Prueba de A1 con Docker real: las IP fijas de caddy y del gateway no pueden quedar ocupadas por
# contenedores con IP dinámica que arrancan antes (orden de depends_on de compose.demo.yaml).
# - Lee subnet, ip_range e IP fijas de compose.demo.yaml (no las repite a mano).
# - Crea redes y contenedores PROPIOS (nombre único, etiqueta scs.test=network) con la imagen de
#   postgres ya fijada en compose (solo ejecuta "sleep"), y los elimina al terminar (trap).
# - Control negativo: las mismas redes SIN ip_range, para mostrar el fallo que corrige A1.
# No usa Compose ni toca redes o contenedores existentes. Si alguna subred ya está en uso en el
# host, la prueba se detiene sin crear nada.
# Uso: deploy/demo/tests/run-network-tests.sh
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE="$(cd "$HERE/.." && pwd)/compose.demo.yaml"
host_path() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
python_bin=''
for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import yaml' >/dev/null 2>&1; then
    python_bin="$(command -v "$candidate")"; break
  fi
done
[ -n "$python_bin" ] || { echo "ERROR: se necesita Python con PyYAML" >&2; exit 1; }

# Salida: líneas "net <red> <subnet> <ip_range>" y "member <red> <servicio> <ip|-> <orden>".
spec="$("$python_bin" -c '
import sys, yaml
c = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))
svcs = c["services"]
def depth(name, seen=()):
    deps = svcs[name].get("depends_on") or {}
    return 0 if not deps else 1 + max(depth(d, seen + (name,)) for d in deps)
for net in ("frontdoor", "app"):
    pool = c["networks"][net]["ipam"]["config"][0]
    print("net", net, pool["subnet"], pool.get("ip_range", "-"))
    for name, s in svcs.items():
        if "profiles" in s:
            continue
        opts = (s.get("networks") or {})
        if net in opts:
            ip = (opts[net] or {}).get("ipv4_address", "-")
            print("member", net, name, ip, depth(name))
' "$(host_path "$COMPOSE")" | tr -d '\r')"
IMAGE="$("$python_bin" -c 'import sys,yaml;print(yaml.safe_load(open(sys.argv[1],encoding="utf-8"))["services"]["postgres"]["image"])' "$(host_path "$COMPOSE")" | tr -d '\r')"

RUN_ID="scs-nettest-$(date +%Y%m%d%H%M%S)-$$"
CONTAINERS=(); NETWORKS=()
cleanup() {
  local x
  for x in "${CONTAINERS[@]}"; do docker rm -fv "$x" >/dev/null 2>&1 || true; done
  for x in "${NETWORKS[@]}"; do docker network rm "$x" >/dev/null 2>&1 || true; done
}
trap cleanup EXIT

# Las subredes no deben estar en uso en el host (no se tocan redes ajenas).
mapfile -t host_networks < <(docker network ls -q)
in_use="$(docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}} {{end}}' "${host_networks[@]}")"
while read -r kind net subnet _; do
  [ "$kind" = net ] || continue
  if grep -qw -- "$subnet" <<<"$in_use"; then echo "ERROR: la subred $subnet ($net) ya existe en el host; no se ejecuta" >&2; exit 1; fi
done <<<"$spec"

failures=0; passed=0
ok() { echo "OK    $1"; passed=$((passed + 1)); }
ko() { echo "FALLO $1"; failures=$((failures + 1)); }

# escenario: con|sin (ip_range). Se ejecuta en ESTE shell (sin $(...)) para que el trap vea los recursos;
# deja en STATIC_FAIL el número de IP fijas no asignadas.
STATIC_FAIL=0
scenario() {
  local mode="$1" kind net subnet range name ip netname cname out got
  STATIC_FAIL=0
  while read -r kind net subnet range; do
    [ "$kind" = net ] || continue
    netname="$RUN_ID-$mode-$net"
    local args=(--driver bridge --internal --subnet "$subnet" --label scs.test=network --label "scs.test.run=$RUN_ID")
    [ "$mode" = con ] && args+=(--ip-range "$range")
    NETWORKS+=("$netname")
    docker network create "${args[@]}" "$netname" >/dev/null
    # Orden de arranque de compose: menor profundidad de depends_on primero; IP dinámicas antes que fijas
    # del mismo nivel (el peor caso para A1).
    while read -r _ _ name ip _; do   # 5.º campo: profundidad (ya ordenado)
      cname="$RUN_ID-$mode-$net-$name"
      local ipopt=()
      [ "$ip" != - ] && ipopt=(--ip "$ip")
      CONTAINERS+=("$cname")
      if out="$(MSYS_NO_PATHCONV=1 docker run -d --name "$cname" --network "$netname" "${ipopt[@]}" \
                --mount type=tmpfs,destination=/var/lib/postgresql/data \
                --label scs.test=network --label "scs.test.run=$RUN_ID" --entrypoint sleep "$IMAGE" 120 2>&1)"; then
        got="$(docker inspect -f "{{(index .NetworkSettings.Networks \"$netname\").IPAddress}}" "$cname")"
        echo "INFO  [$mode ip_range] $net: $name -> $got (fija: $ip)"
        if [ "$ip" != - ] && [ "$got" != "$ip" ]; then STATIC_FAIL=$((STATIC_FAIL + 1)); fi
        if [ "$mode" = con ] && [ "$ip" = - ]; then
          if "$python_bin" -c 'import ipaddress,sys;sys.exit(0 if ipaddress.ip_address(sys.argv[1]) in ipaddress.ip_network(sys.argv[2]) else 1)' "$got" "$range"; then
            ok "$net: $name (dinámica) recibe $got dentro de ip_range $range"
          else ko "$net: $name (dinámica) recibe $got FUERA de ip_range $range"; fi
        fi
      else
        echo "INFO  [$mode ip_range] $net: $name NO arrancó: $(tr '\n' ' ' <<<"$out" | cut -c1-160)"
        if [ "$ip" != - ]; then STATIC_FAIL=$((STATIC_FAIL + 1)); fi
      fi
    done < <(grep "^member $net " <<<"$spec" | awk '{ print $0, ($4 == "-" ? 0 : 1) }' | sort -k5,5n -k6,6n | cut -d' ' -f1-5)
  done <<<"$spec"
}

echo "Imagen auxiliar: $IMAGE"
echo "== Con ip_range (compose.demo.yaml) =="
scenario con
if [ "$STATIC_FAIL" = 0 ]; then ok "con ip_range: caddy y gateway obtienen sus IP fijas aunque arranquen después"
else ko "con ip_range: $STATIC_FAIL IP fija(s) no asignadas"; fi

echo "== Control negativo: mismas redes SIN ip_range =="
cleanup; CONTAINERS=(); NETWORKS=()
scenario sin
if [ "$STATIC_FAIL" -gt 0 ]; then ok "sin ip_range se reproduce el defecto A1 ($STATIC_FAIL IP fija(s) ocupada(s) por contenedores dinámicos)"
else ko "sin ip_range no se reprodujo el defecto: el control negativo no demuestra nada"; fi

echo
echo "RESUMEN: $passed aprobadas, $failures fallida(s)"
[ "$failures" -eq 0 ]
