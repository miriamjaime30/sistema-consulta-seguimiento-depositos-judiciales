# TASK-64J-INFRASTRUCTURE-COST-REMEDIATION-01

**Fecha de consulta y elaboración:** 2026-12-01  
**Repositorio:** `TASK-62K-rewrite`  
**Rama:** `task-62e-sanitized`  
**HEAD:** `012ecdddd623f2a511e5c7eebaae3a0862833028`  
**Referencias:** `docs/k6/infrastructure-cost-01.md`, `docs/k6/revision-independiente-infrastructure-cost-01.md`, `docs/k6/infrastructure-readiness-01.md`, `docs/k6/infrastructure-readiness-02.md`  
**Estado:** **Remediación documental completada; no crea cuentas, no habilita facturación y no inicia `TASK-64K`.**

---

## 1. Corrección integral de costes en Hetzner Cloud (`CPX41`)

*(Precios oficiales consultados el **2026-12-01** en `https://www.hetzner.com/cloud/` y documentación de facturación Hetzner; redondeo por hora completa).*

### 1.1. Desglose de conceptos facturables y tratamiento fiscal
- **Instancia `CPX41` (8 vCPU compartida AMD EPYC, 16 GB RAM, 240 GB NVMe, 20 TB tráfico EU):** `€0.1939 / hora` (tope mensual `€120.99`, tarifa neta del proveedor).
- **IPv4 primaria:** **`€0.50 / mes`** (prorrateado por hora ≈ `€0.0007 / hora`, neto). *(Opcionalmente `€0.00` en configuración IPv6-only, pero normalmente necesaria para acceso SSH/pull desde redes IPv4 en Perú).*
- **Almacenamiento base (`240 GB NVMe`) y tráfico EU (`20 TB`):** incluidos en el precio de `CPX41` (`€0.00` extra si no se crean volúmenes adicionales ni snapshots permanentes).
- **Diferenciación fiscal para cliente ubicado en Perú (sin asesoría tributaria):**
  - **IVA alemán / Unión Europea (0%):** para clientes residentes fuera de la UE (como Perú), las tarifas publicadas por Hetzner son netas y habitualmente aplican 0% de IVA alemán/UE.
  - **Posible IGV peruano (18%):** los servicios digitales transfronterizos pueden estar sujetos a 18% de IGV en Perú según medio de pago o régimen de retención local aplicable.
  - **Comisiones y margen presupuestario (~3% adicional sobre el neto, totalizando +21% preventivo):** cubre posibles cargos bancarios/cambiarios internacionales y variaciones de redondeo horario.
  - **Nota aclaratoria:** esta estimación **no constituye asesoría ni tratamiento tributario definitivo**.

### 1.2. Diferenciación exacta: 8 horas vs. 24 horas vs. mensual

| Horizonte | `CPX41` base (neto, 0% IVA UE) | IPv4 primaria (neto) | Total neto proveedor | Estimación preventiva (+18% IGV potencial + ~3% comisiones/margen) |
|---|---|---|---|---|
| **8 horas (1 campaña)** | `€1.5512` (`€1.55`) | `~€0.01` | **`€1.56`** | **`~€1.89`** |
| **24 horas (contingencia)** | `€4.6536` (`€4.65`) | `~€0.02` | **`€4.67`** | **`~€5.65`** *(supera €5.00)* |
| **Mensual (si NO se elimina)** | `€120.99` (tope) | `€0.50` | **`€121.49`** | **`~€147.00`** |

### 1.3. Presupuesto máximo preventivo por campaña
- El tope anterior de `€5.00` resultaba insuficiente si una corrida alcanzaba 24 horas con impuestos locales y comisiones (`~€5.65`).
- **Presupuesto máximo preventivo recomendado:** **`€6.50 EUR` (o `$7.50 USD` equivalentes)** por campaña, **entendido como techo preventivo de gasto y no como factura fiscal exacta**. Cubre hasta 24 h con margen preventivo (`~€5.65`) más contingencia cambiaria. Para una campaña nominal de 8 horas (`~€1.89` preventivo), el consumo esperado queda por debajo del 30% de ese tope.

### 1.4. Regla crítica de facturación: apagar (`power off`) vs. eliminar (`delete`)
- En Hetzner Cloud (y en discos/IPs de GCP/Azure), **apagar (`power off`) una VM NO detiene la facturación**: el servidor, la IPv4 primaria y los volúmenes siguen cobrando normalmente.
- La facturación únicamente se detiene al **eliminar (`delete`)** el servidor, la IP primaria asociada y cualquier volumen o snapshot residual (`hcloud server delete`, `hcloud primary-ip delete` si se creó desacoplada, `hcloud volume delete`).

---

## 2. Mecanismo verificable de destrucción automática a las 8 horas y gobierno del token API

> **Estado de validación:** diseño documental **`PENDIENTE`**. No se han ejecutado todavía pruebas reales de destrucción automática ni de seguridad del token API.

Dado que Hetzner Cloud **no** ofrece un TTL nativo de autodestrucción en su consola web y sus alertas de uso (*Cost Limit*) son solo correos informativos:

1. **Control primario ejecutable (externo a la VM):**
   - Al aprovisionar la VM desde el host de control/CI, registrar `SERVER_ID` (y los IDs de `primary-ip` y `volume` si los hubiera) y programar un temporizador externo de 8 horas (`systemd-run --on-active=8h` en el runner Linux de control o workflow programado de CI) que ejecute `hcloud server delete "$SERVER_ID"`, elimine cualquier `primary-ip` o `volume` asociado/residual y verifique explícitamente `hcloud server describe "$SERVER_ID"` (`not found`) junto con `hcloud server list`, `hcloud primary-ip list` y `hcloud volume list` vacíos.
2. **Gobierno y seguridad del token API de Hetzner (`Read & Write`):**
   - **Proyecto exclusivo:** el token debe pertenecer a un proyecto Hetzner dedicado exclusivamente a la campaña k6, sin otros recursos compartidos.
   - **Almacenamiento exclusivo externo:** el token `Read & Write` (único nivel de escritura disponible en Hetzner Cloud) debe residir **únicamente** en el host de control/CI externo protegido (gestor de secretos/archivo `0600`), **nunca** dentro de la VM desechable, en el repositorio, en argumentos de procesos (`argv`) ni en logs.
   - **Privilegio mínimo y exposición temporal:** habilitar/inyectar el token únicamente durante la ventana de aprovisionamiento y destrucción, evitando su persistencia en shells o entornos heredados.
   - **Rotación y revocación:** rotar y revocar el token inmediatamente en Hetzner Console al finalizar la campaña o ante cualquier incidente/sospecha de exposición.
3. **Controles complementarios (no sustituyen la destrucción verificada):**
   - Un temporizador local dentro de la VM (`launcher.py down` + apagado del OS) y las alertas por correo en Hetzner Console al 50% (`€3.25`) y 80% (`€5.20`) son **únicamente complementarios**: no detienen la facturación ni garantizan la eliminación de recursos en el proveedor.
4. **Manejo de fallos y contingencia obligatoria:**
   - Si falla el runner externo, expira/falla el token o se pierde conectividad con la API, la VM continuará facturando a razón de `€0.1939/h` (más IPv4 e impuestos/comisiones aplicables) hasta alcanzar el tope mensual (`€121.49` neto).
   - **Contingencia obligatoria:** ante fallo del automatismo o alerta de correo, el operador debe ejecutar manualmente el borrado completo desde consola/CLI, verificar `server`/`primary-ip`/`volume` vacíos, revocar el token y registrar el incidente en bitácora.
5. **Requisito previo a `TASK-64K` (prueba en seco):**
   - Antes de autorizar `TASK-64K`, es obligatorio ejecutar una **prueba en seco** verificable del mecanismo de destrucción automática sobre una VM desechable vacía, comprobando la eliminación del servidor, IPv4 y volúmenes residuales y documentando la evidencia obtenida.

---

## 3. Impacto de vCPU compartida y latencia Perú–Europa

- **vCPU compartida (`CPX41`) en `stress.js`:** `CPX41` usa 8 vCPU compartidas (AMD EPYC *regular performance*), no núcleos dedicados (`CCX`). Durante `stress.js` (20 VUs) puede producirse *CPU steal* (`%st`) por contención con otros inquilinos del host físico, elevando artificialmente `p95`/`p99`. Por ello:
  - Debe registrarse `%st` (`mpstat` / `vmstat`) durante `stress.js`.
  - Si `%st > 2%`, las latencias observadas se consideran válidas para probar estabilidad funcional/errores bajo carga, **no** como línea base absoluta de capacidad productiva.
- **Latencia Perú–Europa (~150–220 ms RTT):**
  - **No afecta** a las métricas HTTP medidas por k6, porque `k6-driver` corre dentro de la propia VM contra `http://api-gateway:8080` a través de la red bridge `clients_internal`.
  - **Sí afecta** únicamente a la sesión SSH interactiva del operador desde Perú y al tiempo de `docker pull` si el registry de las imágenes de aplicación está ubicado en América.

---

## 4. Evaluación específica: Microsoft Azure for Students (Perú)

*(Documentación oficial consultada el **2026-12-01**: [Azure for Students](https://azure.microsoft.com/en-us/free/students/), [Azure Education Hub FAQ](https://learn.microsoft.com/en-us/azure/education-hub/azure-dev-tools-teaching/program-faq#azure-for-students), [Azure Policy Region Restriction](https://learn.microsoft.com/en-us/azure/governance/policy/samples/built-in-policies) y [Azure Pricing Calculator](https://azure.microsoft.com/en-us/pricing/calculator/)).*

1. **Crédito y vigencia:** **$100 USD** de crédito gratuito válido por **12 meses** (el saldo no usado no se transfiere tras vencer los 12 meses).
2. **Registro sin tarjeta y requisitos académicos (Perú):** **No requiere tarjeta de crédito**. Exige tener al menos 18 años, estar matriculado a tiempo completo en una institución educativa acreditada que otorgue títulos y verificar la identidad mediante el correo electrónico institucional académico.
3. **Restricciones de suscripción, regiones, cuotas y SKU:**
   - **Regiones:** Microsoft aplica políticas automáticas del sistema (`sys.regionrestriction`) que restringen el despliegue a un subconjunto limitado de regiones permitidas.
   - **Cuotas vCPU y SKUs:** las suscripciones gratuitas/estudiantiles suelen tener cuotas muy bajas (frecuentemente **límite de 4 vCPU** en total por familia/región) y errores frecuentes de `SkuNotAvailable` o capacidad.
   - **Disponibilidad de VM Linux x86-64 de 8 vCPU y 16 GiB RAM:** Aunque comercialmente existen SKUs como `Standard_F8s_v2` (8 vCPU, 16 GiB RAM, `$0.3380/h` en East US) o `Standard_D8s_v5` (8 vCPU, 32 GiB RAM, `$0.3840/h` en East US), **no puede asumirse que Azure for Students permita desplegar una VM de 8 vCPU** por la restricción típica de 4 vCPU. Su disponibilidad real en la suscripción queda **`PENDIENTE`** (no verificable sin crear la cuenta).
4. **Costes estimados sobre el crédito de $100 USD (East US, referencia comercial):**
   - `Standard_F8s_v2` (8 vCPU / 16 GiB): `$0.3380/h` -> **8 h = `$2.70`**.
   - Managed Disk (p. ej. 128 GB `P10` ≈ `$19.70/mes` ≈ `$0.027/h` o `E10` Standard SSD menor): **8 h ≈ `$0.22`**.
   - Standard Public IP: `~$0.004/h` -> **8 h ≈ `$0.03`**.
   - Egreso de red: primeros GB reducidos / mínimos para solo `pull` y métricas (`~$0.00–$0.10`).
   - **Total estimado 8 h (consumido del crédito de $100):** **`~$2.95–$3.05 USD`** (o si quedara limitada a 4 vCPU como `Standard_F4s_v2` / `B4ms`, menor coste pero riesgo de contención frente a 5.25 vCPU).
5. **Riesgos de cargos accidentales y permanencia en modalidad estudiantil:**
   - La suscripción inicia con **Spending Limit activo ($0 de cargo adicional)** y **sin tarjeta vinculada**: si se agotan los $100 USD o vencen los 12 meses, Azure **suspende/deshabilita** los servicios sin cobrar.
   - **Condición obligatoria:** **no actualizar** a *Pay-As-You-Go* (actualización que exige contactar a soporte y registrar tarjeta).
   - **Riesgo de agotamiento prematuro del crédito:** dejar discos administrados o IPs públicas sin eliminar tras `Stopped (deallocated)` sigue consumiendo el crédito de $100 USD; debe eliminarse el **Resource Group** completo (`az group delete`) al terminar las 8 horas.

---

## 5. Comparación final: Azure for Students vs. Hetzner `CPX41`

| Criterio | Hetzner Cloud `CPX41` | Microsoft Azure for Students |
|---|---|---|
| **Coste real campaña 8 h** | **`~€1.56` neto (`~€1.89` bruto c/IVA)** | **`~$2.95–$3.05 USD` contra crédito gratuito de $100** (`$0` desembolso sin tarjeta) |
| **Capacidad 8 servicios + `k6-driver`** | **Confirmada comercialmente (8 vCPU / 16 GB RAM / 240 GB NVMe)** | **INCIERTA / PENDIENTE** (frecuente tope de 4 vCPU en cuentas Student; si es 4 vCPU, insuficiente para 5.25 vCPU sin contención) |
| **Controles de seguridad** | VM dedicada, disco propio, `systemd` `0600` / mTLS, firewall cloud | VM dedicada, NSG, `systemd` `0600` / mTLS, Resource Group aislado |
| **Riesgo de cargos inesperados** | Medio si se olvida eliminar (tope mensual `€121.49` + IVA en tarjeta) | **Nulo en tarjeta** (sin tarjeta + Spending Limit $0; solo riesgo de agotar los $100 de crédito) |
| **Destrucción automática a las 8 h** | Requiere timer/CI externo (`hcloud server delete`) | Posible vía Azure Automation / Logic App / CLI externo (`az group delete`); `Auto-shutdown` nativo **no** elimina discos/IP |
| **Limitaciones de medición** | vCPU compartida (`%st` en `stress.js`) + RTT ~150–220 ms solo para SSH desde Perú | Posible restricción a 4 vCPU (`SkuNotAvailable`) y regiones permitidas por `sys.regionrestriction` |

### Recomendación final
1. **Candidato preliminar principal:** **Hetzner Cloud `CPX41` (8 vCPU, 16 GB RAM, 240 GB NVMe)** con presupuesto preventivo máximo de **`€6.50 EUR` por campaña** y destrucción automática externa a las 8 horas (`hcloud server delete` + limpieza de `primary-ip`/`volume`). **Estado:** candidato preliminar económico-técnico, **no infraestructura aprobada para ejecutar k6** (`TASK-64K` permanece **`NO APTO`** hasta completar los 10 criterios de `infrastructure-readiness-01.md` y la prueba en seco de destrucción automática y gobierno del token API). **Motivo de selección preliminar:** garantiza comercialmente los **8 vCPU / 16 GB RAM** necesarios para los 8 servicios + `k6-driver` sin incertidumbre de cuota estudiantil de 4 vCPU y con coste preventivo bajo (`~€1.89` por 8 h).
2. **Alternativa de respaldo recomendada:** **Microsoft Azure for Students** (sin tarjeta, `$100 USD` de crédito) **condicionada** a verificar, en el momento en que el estudiante decida habilitarla por su cuenta, si la suscripción asignada permite cuota de **8 vCPU** en una región habilitada (`Standard_F8s_v2` o `Standard_D8s_v5`). Si la cuota queda limitada a 4 vCPU, solo serviría para pruebas funcionales `smoke.js`, no para `stress.js` holgado. *(GCP `e2-standard-8` queda como segunda alternativa cloud de pago en América si se prefiere baja latencia SSH desde Perú).*
