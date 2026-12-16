# Pruebas E2E (Playwright)

Pruebas de extremo a extremo en un navegador real (Chromium) contra el sistema **desplegado**.
Recorren los flujos de los tres roles con los datos sintéticos de demostración.

| Archivo | Qué comprueba |
|---|---|
| `01-publico.spec.ts` | HTTPS y cabeceras de seguridad, redirección al login, credenciales inválidas, endpoints internos ocultos (404) y API sin token (401/403) |
| `02-beneficiario.spec.ts` | Portal del beneficiario: resumen, lista y filtro de depósitos, detalle, expedientes vinculados y bloqueo del área judicial |
| `03-personal-judicial.spec.ts` | Pestañas de registro visibles, consulta de expediente y de depósito |
| `04-validador.spec.ts` | Sin pestañas de registro y bandeja "cuatro ojos" con la solicitud pendiente (sin aprobarla) |

Las pruebas **no modifican datos**: solo consultan. Se ejecutan con un solo *worker* para respetar el
límite de 10 inicios de sesión por minuto de Caddy.

## Ejecución local

```bash
cd e2e
npm ci
npx playwright install chromium
export E2E_JUDICIAL_PASSWORD='...' E2E_VALIDADOR_PASSWORD='...' E2E_BENEFICIARIO_PASSWORD='...'
npx playwright test            # contra la demo en Azure
E2E_BASE_URL=http://localhost npx playwright test   # contra otro entorno
npx playwright show-report     # informe HTML con trazas de los fallos
```

Las contraseñas nunca se guardan en el repositorio. Sin ellas, las pruebas por rol se omiten y solo
corren las públicas.

## En GitHub Actions

`.github/workflows/e2e.yml` se ejecuta a diario y a demanda (*Run workflow*). Lee las contraseñas de
los secretos del repositorio `E2E_JUDICIAL_PASSWORD`, `E2E_VALIDADOR_PASSWORD` y
`E2E_BENEFICIARIO_PASSWORD`, y publica el informe HTML como artefacto.
