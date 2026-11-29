# Pruebas k6 del portal del beneficiario

Scripts focalizados para medir consultas del portal. No crean datos, no ejecutan el inicio de sesión y no cambian información: requieren un token temporal emitido por el entorno de pruebas y consultan únicamente los recursos asociados al beneficiario de ese token.

## Contrato cubierto

El `judicial-service` expone estas rutas bajo `/api/v1`:

- `GET /mis-expedientes?page=0&size=20`
- `GET /mis-depositos?page=0&size=20`
- Opcional: `GET /mis-depositos/{id}` y `GET /mis-depositos/{id}/historial`

Las listas responden con `content`, `page`, `size`, `totalElements`, `totalPages`, `first` y `last`. El depósito y su historial se consultan solo si se proporciona `K6_DEPOSITO_ID`. Las consultas se autentican con Bearer token; el usuario debe tener rol `BENEFICIARIO` y los permisos `BENEFICIARIO_EXPEDIENTE_CONSULTAR` y `BENEFICIARIO_DEPOSITO_CONSULTAR`.

Los parámetros de paginación siguen las restricciones del controlador: `page >= 0`, `1 <= size <= 50`. `K6_EXPEDIENTE_ID` filtra la lista de depósitos y debe ser un ID de prueba que pertenezca al beneficiario del token. El identificador opcional de depósito debe pertenecerle y tener una publicación consultable. Los scripts no incluyen IDs, tokens ni datos personales.

## Preparar el entorno

Instala k6 siguiendo el procedimiento aprobado para tu equipo. Usa solo una instancia local o un entorno de pruebas aislado autorizado; no apuntes estos scripts a producción ni a servicios compartidos. La URL debe ser el origen del API Gateway del entorno, sin ruta, parámetros ni fragmento.

En PowerShell, asigna valores de la sesión de prueba sin guardarlos en archivos versionados:

```powershell
$env:K6_BASE_URL = 'http://127.0.0.1:<puerto-local-del-gateway>'
$env:K6_TOKEN = '<token-temporal-de-beneficiario-de-prueba>'
# Opcionales; solo usa IDs existentes y autorizados para ese beneficiario:
$env:K6_EXPEDIENTE_ID = '<id-de-expediente-de-prueba>'
$env:K6_DEPOSITO_ID = '<id-de-deposito-de-prueba>'
# Opcionales; valores predeterminados: página 0 y tamaño 20:
$env:K6_PAGE = '0'
$env:K6_SIZE = '20'
```

No compartas la salida de comandos que pudiera incluir el token. El token no se imprime por los scripts. Los destinos loopback se permiten directamente; para otro host, define `K6_ALLOW_NON_LOCAL=1` solo después de confirmar que se trata de un entorno aislado autorizado.

## Ejecutar

Desde la raíz del repositorio:

```powershell
k6 run performance/k6/smoke.js
k6 run performance/k6/load.js
```

El smoke es una sola iteración que consulta ambas listas y, si se configuró, el detalle y el historial del depósito. El load aumenta gradualmente de 1 a 5 usuarios virtuales durante dos minutos aproximadamente. Revisa que la instancia permanezca aislada antes de ejecutarlo.

El stress test es deliberadamente independiente y no forma parte de la primera medición:

```powershell
k6 run performance/k6/stress.js
```

Ejecuta stress únicamente en un entorno aislado con autorización y capacidad supervisada. No lo ejecutes contra contenedores persistentes, producción ni servicios compartidos.

El script exige además `$env:K6_ALLOW_STRESS = '1'` como confirmación explícita antes de comenzar.

## Umbrales iniciales

Los scripts establecen objetivos provisionales, no resultados ni garantías de capacidad:

- p95 de cada consulta: menos de 3 segundos.
- solicitudes HTTP fallidas: menos del 1%.
- checks funcionales de estado y estructura: 100%.

Si el entorno tiene pocos datos, una lista vacía sigue siendo una respuesta válida siempre que conserve la estructura paginada. Un `401`/`403` indica token o permisos no válidos; un `404` en detalle/historial suele indicar que el ID no está disponible para ese beneficiario. Esos casos deben corregirse en los datos/configuración de prueba, no relajando los checks.

## Métricas y límites

k6 reporta `http_req_duration`, `http_req_failed`, `iterations`, `vus` y `functional_checks`; las peticiones se etiquetan por operación (`expedientes_list`, `depositos_list`, `deposito_detail`, `deposito_history`). No se incluyen credenciales ni payloads en logs.

La medición cubre consultas HTTP y no login, escritura, publicación de cambios ni una sesión de navegador. El valor de `K6_TOKEN` debe generarse fuera del script mediante el mecanismo de autenticación aprobado para el entorno. La latencia observada depende de hardware, datos, red y configuración; registra esos datos junto con cada resultado antes de compararlo.
