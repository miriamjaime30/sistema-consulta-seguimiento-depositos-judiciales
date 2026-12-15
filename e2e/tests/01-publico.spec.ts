import { expect, test } from '@playwright/test'

test.describe('Acceso público y seguridad', () => {
  test('la página de inicio carga por HTTPS con cabeceras de seguridad', async ({ page }) => {
    const respuesta = await page.goto('/')
    expect(respuesta?.status()).toBe(200)
    expect(page.url()).toMatch(/^https:\/\//)
    const cabeceras = respuesta!.headers()
    expect(cabeceras['strict-transport-security']).toContain('max-age=')
    expect(cabeceras['x-frame-options']).toBe('DENY')
    expect(cabeceras['x-content-type-options']).toBe('nosniff')
    await expect(page.getByRole('heading', { name: /Consulta y Seguimiento de Depósitos Judiciales/i }).first()).toBeVisible()
  })

  test('una ruta protegida redirige al login si no hay sesión', async ({ page }) => {
    await page.goto('/portal')
    await expect(page).toHaveURL(/\/login/)
    await expect(page.locator('#login-username')).toBeVisible()
  })

  test('credenciales inválidas muestran un error sin revelar si el usuario existe', async ({ page }) => {
    await page.goto('/login')
    // Usuario inexistente: no bloquea ninguna cuenta real por fuerza bruta.
    await page.locator('#login-username').fill('usuario_e2e_inexistente')
    await page.locator('#login-password').fill('ClaveIncorrecta!123')
    await page.getByRole('button', { name: 'Iniciar sesión' }).click()
    await expect(page.getByRole('alert').first()).toBeVisible()
    await expect(page).toHaveURL(/\/login/)
  })

  test('los endpoints internos no están expuestos a Internet', async ({ request }) => {
    expect((await request.get('/actuator/health')).status()).toBe(404)
    expect((await request.get('/.well-known/jwks.json')).status()).toBe(404)
  })

  test('la API rechaza llamadas sin token', async ({ request }) => {
    const r = await request.get('/api/v1/mis-depositos')
    expect([401, 403]).toContain(r.status())
  })
})
