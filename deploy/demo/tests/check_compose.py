"""Aserciones sobre la salida de `docker compose config --format json` de compose.demo.yaml."""
import ipaddress
import json
import sys

cfg = json.load(open(sys.argv[1], encoding="utf-8"))
services = cfg["services"]
failures = []


def check(condition, message):
    print(("OK    " if condition else "FALLO ") + message)
    if not condition:
        failures.append(message)


def nets(name):
    return set((services[name].get("networks") or {}).keys())


def targets(name):
    # La sintaxis corta se normaliza a /run/secrets/<nombre>; la larga conserva el target escrito.
    return {s.get("target", s["source"]).rsplit("/", 1)[-1] for s in services[name].get("secrets", [])}


# 1. Puertos: solo Caddy publica, exactamente 80 y 443.
published = {name: s.get("ports", []) for name, s in services.items() if s.get("ports")}
check(set(published) == {"caddy"}, "solo caddy publica puertos")
caddy_ports = sorted((str(p.get("published")), str(p.get("target"))) for p in published.get("caddy", []))
check(caddy_ports == [("443", "443"), ("80", "80")], f"caddy publica solo 80 y 443 {caddy_ports}")
check(not any(s.get("expose") for s in services.values()), "ningún servicio usa expose")

# 2. Redes.
n = cfg["networks"]
check(not n["edge"].get("internal", False), "edge tiene salida (ACME)")
for internal in ("frontdoor", "app", "data"):
    check(n[internal].get("internal") is True, f"{internal} es internal")
expected = {
    "caddy": {"edge", "frontdoor"}, "frontend": {"frontdoor"}, "api-gateway": {"frontdoor", "app"},
    "identity-service": {"app", "data"}, "judicial-service": {"app", "data"}, "reports-service": {"app", "data"},
    "postgres": {"data"}, "redis": {"data"}, "rabbitmq": {"data"}, "identity-bootstrap": {"data"},
}
for name, want in expected.items():
    check(nets(name) == want, f"{name} conectado a {sorted(want)} (actual {sorted(nets(name))})")
check(services["caddy"]["networks"]["frontdoor"].get("ipv4_address") == "172.30.10.2", "caddy con IP fija 172.30.10.2")
check(services["api-gateway"]["networks"]["frontdoor"].get("ipv4_address") == "172.30.10.3", "gateway con IP fija 172.30.10.3 en frontdoor")
check(services["api-gateway"]["networks"]["app"].get("ipv4_address") == "172.30.20.2", "gateway con IP fija 172.30.20.2 en app")

# 2b. IP fijas reservadas (A1): toda red con IP fijas declara ip_range dentro de su subred, las subredes no
#     se solapan y ninguna IP fija cae dentro del rango dinámico (ni es red, gateway o broadcast).
static_ips = {}  # red -> {servicio: ip}
for name, s in services.items():
    for net, opts in (s.get("networks") or {}).items():
        if opts and opts.get("ipv4_address"):
            static_ips.setdefault(net, {})[name] = ipaddress.ip_address(opts["ipv4_address"])
subnets = {}
for net, spec in n.items():
    for pool in ((spec.get("ipam") or {}).get("config") or []):
        if pool.get("subnet"):
            subnets.setdefault(net, []).append(ipaddress.ip_network(pool["subnet"]))
names = sorted(subnets)
for i, a in enumerate(names):
    for b in names[i + 1:]:
        clash = [(x, y) for x in subnets[a] for y in subnets[b] if x.overlaps(y)]
        check(not clash, f"subredes de {a} y {b} sin solapamiento")
check(set(static_ips) == {"frontdoor", "app"}, f"IP fijas solo en frontdoor y app ({sorted(static_ips)})")
for net, ips in sorted(static_ips.items()):
    pools = ((n[net].get("ipam") or {}).get("config") or [])
    check(len(pools) == 1, f"{net}: un único pool IPAM ({len(pools)})")
    if len(pools) != 1:
        continue
    pool = pools[0]
    check(bool(pool.get("subnet")), f"{net}: subnet declarada")
    check(bool(pool.get("ip_range")), f"{net}: ip_range declarado (reserva las IP fijas)")
    if not (pool.get("subnet") and pool.get("ip_range")):
        continue
    subnet = ipaddress.ip_network(pool["subnet"])
    ip_range = ipaddress.ip_network(pool["ip_range"])
    gateway = ipaddress.ip_address(pool["gateway"]) if pool.get("gateway") else subnet.network_address + 1
    check(ip_range.subnet_of(subnet), f"{net}: ip_range {ip_range} dentro de {subnet}")
    dynamic = [h for h in ip_range if h not in (subnet.network_address, subnet.broadcast_address, gateway)]
    dynamic_members = [m for m, s in services.items() if net in (s.get("networks") or {}) and m not in ips]
    check(len(dynamic) >= len(dynamic_members),
          f"{net}: ip_range con {len(dynamic)} IP dinámicas para {len(dynamic_members)} servicio(s) sin IP fija")
    for svc, ip in sorted(ips.items()):
        check(ip in subnet, f"{net}: IP fija de {svc} ({ip}) dentro de {subnet}")
        check(ip not in ip_range, f"{net}: IP fija de {svc} ({ip}) fuera de ip_range {ip_range}")
        check(ip not in (subnet.network_address, subnet.broadcast_address, gateway),
              f"{net}: IP fija de {svc} ({ip}) no es red, broadcast ni gateway")
    check(len(set(ips.values())) == len(ips), f"{net}: IP fijas sin duplicados")

# 3. Secretos: archivos individuales con los nombres exactos que resuelve configtree.
expected_targets = {
    "identity-service": {"IDENTITY_DB_PASSWORD", "IDENTITY_DB_ADMIN_PASSWORD", "REDIS_PASSWORD", "JWT_RSA_PRIVATE_KEY_PEM"},
    "judicial-service": {"spring.datasource.password", "spring.flyway.password", "RABBITMQ_PASSWORD",
                         "spring.data.redis.password"},
    "reports-service": {"SPRING_DATASOURCE_PASSWORD", "SPRING_FLYWAY_PASSWORD", "RABBITMQ_PASSWORD"},
    "identity-bootstrap": {"IDENTITY_DB_PASSWORD"},
    "redis": {"redis_auth.conf", "redis_password"},
}
for name, want in expected_targets.items():
    check(targets(name) == want, f"secretos de {name}: {sorted(targets(name))}")
check(len(targets("postgres")) == 10, "postgres recibe 10 secretos (superusuario + 9 del init)")
for name in ("api-gateway", "frontend", "caddy", "rabbitmq"):
    check(not targets(name), f"{name} no recibe secretos de Compose")
for name, s in cfg.get("secrets", {}).items():
    check(bool(s.get("file")), f"secreto {name} es un archivo individual")

# 4. Sin secretos en variables de entorno (solo rutas *_FILE / PASSWORDFILE).
for name, s in services.items():
    for key, value in (s.get("environment") or {}).items():
        sensitive = any(word in key for word in ("PASSWORD", "SECRET", "PEM", "REQUIREPASS")) \
            and not key.endswith(("_FILE", "PASSWORDFILE"))
        check(not sensitive, f"{name}: variable {key} no lleva secretos") if sensitive else None
for name, s in services.items():
    command = " ".join(s.get("command") or [])
    check("requirepass" not in command, f"{name}: sin contraseñas en argumentos") if "requirepass" in command else None

# 5. Bootstrap sin clave RSA, Redis ni migrador.
boot = services["identity-bootstrap"]
env = boot.get("environment") or {}
check(boot.get("profiles") == ["bootstrap"], "identity-bootstrap solo con --profile bootstrap")
check(env.get("SPRING_PROFILES_ACTIVE") == "prod,bootstrap-admin", "bootstrap con prod,bootstrap-admin")
check(not any(k.startswith(("REDIS_", "JWT_", "IDENTITY_DB_ADMIN")) for k in env), "bootstrap sin REDIS_/JWT_/IDENTITY_DB_ADMIN_")
check(env.get("APP_BOOTSTRAPADMIN_PASSWORDFILE", "").startswith("/run/bootstrap/"), "contraseña del bootstrap fuera de /run/secrets")
check(boot.get("restart") == "no", "bootstrap sin reinicio")

# 6. Identidad e IP original.
ienv = services["identity-service"]["environment"]
check(ienv.get("SERVER_TOMCAT_REMOTEIP_REMOTEIPHEADER") == "X-Real-IP", "identity lee X-Real-IP")
check(ienv.get("SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES") == r"172\.30\.20\.2", "identity solo confía en el gateway")
check(ienv.get("SERVER_FORWARDHEADERSSTRATEGY") == "native", "identity con forward-headers-strategy native")
genv = services["api-gateway"]["environment"]
check(not any("TRUSTED_PROXIES" in k or (k.startswith("SPRING_CLOUD_GATEWAY") and "TRUSTED" in k) for k in genv),
      "gateway sin trusted-proxies de Spring Cloud Gateway (descarta X-Forwarded-For entrante)")
# A2: X-Real-IP solo de caddy; A3: identity solo confía en la IP del gateway en app.
caddy_ip = services["caddy"]["networks"]["frontdoor"].get("ipv4_address")
gateway_app_ip = services["api-gateway"]["networks"]["app"].get("ipv4_address")
check(genv.get("APP_SECURITY_REALIP_TRUSTEDPROXIES") == caddy_ip,
      f"gateway acepta X-Real-IP solo de caddy ({genv.get('APP_SECURITY_REALIP_TRUSTEDPROXIES')} == {caddy_ip})")
check(ienv.get("SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES") == (gateway_app_ip or "").replace(".", r"\."),
      "internal-proxies de identity coincide con la IP fija del gateway en app")
issuers = {services[s]["environment"].get("SECURITY_JWT_ISSUER") for s in ("identity-service", "judicial-service", "reports-service")}
issuers.add(genv.get("JWT_ISSUER_URI"))
check(len(issuers) == 1, f"issuer único en los cuatro servicios {issuers}")

# 7. Reports: listener y sweeper activos, DLQ publisher desactivado, Flyway con migrador.
renv = services["reports-service"]["environment"]
check(renv.get("RABBITMQ_LISTENER_ENABLED") == "true" and renv.get("INBOX_SWEEPER_ENABLED") == "true", "reports: listener y sweeper activos")
check(renv.get("DLQ_PUBLISHER_ENABLED") == "false", "reports: DLQ publisher desactivado (D3)")
check(renv.get("SPRING_FLYWAY_ENABLED") == "true" and renv.get("SPRING_FLYWAY_USER") == "reports_migrator", "reports: Flyway con reports_migrator")

# 8. Recursos, endurecimiento e imágenes.
for name, s in services.items():
    check(bool(s.get("mem_limit")), f"{name} con límite de memoria")
    check("no-new-privileges:true" in (s.get("security_opt") or []), f"{name} con no-new-privileges")
for name in ("postgres", "redis", "rabbitmq"):
    check("@sha256:" in services[name]["image"], f"{name} fijado por digest")
check(services["postgres"].get("restart") == "no", "postgres sin reinicio automático en la primera inicialización")
# B1: healthcheck exige la marca de 99 y pg_isready; los consumidores esperan a service_healthy.
pg_health = " ".join(services["postgres"]["healthcheck"]["test"])
check("test -f /var/lib/postgresql/data/.scs-init-verified &&" in pg_health and "pg_isready" in pg_health,
      "healthcheck de postgres exige la marca .scs-init-verified y pg_isready")
for name, s in services.items():
    dep = (s.get("depends_on") or {}).get("postgres")
    if dep is not None:
        check(dep.get("condition") == "service_healthy", f"{name} espera a postgres service_healthy")
check(any(v.get("target") == "/opt/scs/scs-init-recovery.sh" and v.get("read_only")
          for v in services["postgres"].get("volumes", [])),
      "scs-init-recovery.sh montado de solo lectura fuera de docker-entrypoint-initdb.d")
check(services["caddy"].get("sysctls", {}).get("net.ipv4.ip_unprivileged_port_start") == "0", "caddy sin root ni capacidades para 80/443")
total = 0
for name, s in services.items():
    if name == "identity-bootstrap":
        continue
    total += int(s["mem_limit"])
check(total <= 5 * 1024 ** 3, f"suma de límites de memoria {total / 1024 ** 3:.2f} GiB <= 5 GiB (B2as_v2: 8 GiB)")

print(f"\nRESUMEN: {len(failures)} fallo(s)")
sys.exit(1 if failures else 0)
