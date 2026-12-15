import { defineConfig, devices } from '@playwright/test'

/**
 * Pruebas E2E en navegador real contra el sistema desplegado.
 *
 * - E2E_BASE_URL: URL del entorno (por defecto, la demo pública en Azure).
 * - Credenciales por variables de entorno (nunca en el repositorio):
 *   E2E_JUDICIAL_USER / E2E_JUDICIAL_PASSWORD, E2E_VALIDADOR_USER / E2E_VALIDADOR_PASSWORD,
 *   E2E_BENEFICIARIO_USER / E2E_BENEFICIARIO_PASSWORD.
 *
 * Se ejecuta con un solo worker para respetar el rate limit de login de Caddy (10/min por IP)
 * y el bloqueo de cuentas por fuerza bruta del identity-service.
 */
export default defineConfig({
  testDir: './tests',
  fullyParallel: false,
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  timeout: 45_000,
  expect: { timeout: 10_000 },
  reporter: [['list'], ['html', { open: 'never' }], ['junit', { outputFile: 'test-results/junit.xml' }]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'https://scs-depositos-ayacucho.northcentralus.cloudapp.azure.com',
    locale: 'es-PE',
    timezoneId: 'America/Lima',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: process.env.CI ? 'retain-on-failure' : 'off',
    // Respeta un proxy HTTP(S) corporativo si el entorno lo define.
    ...(process.env.HTTPS_PROXY ? { proxy: { server: process.env.HTTPS_PROXY } } : {}),
    ...(process.env.E2E_CHROME_PATH ? { launchOptions: { executablePath: process.env.E2E_CHROME_PATH } } : {}),
  },
  projects: [
    { name: 'chromium-desktop', use: { ...devices['Desktop Chrome'] } },
  ],
})
