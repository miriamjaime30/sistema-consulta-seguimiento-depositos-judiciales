import { expect, test, type Page } from '@playwright/test'
import { cerrarSesion, DEMO, hayCredenciales, iniciarSesion } from './helpers'

test.describe.configure({ mode: 'serial' })

test.describe('Área judicial: validador (control cuatro ojos)', () => {
  test.skip(!hayCredenciales('VALIDADOR'), 'Sin credenciales E2E del validador')
  let page: Page

  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage()
    await iniciarSesion(page, 'VALIDADOR')
    await page.goto('/judicial')
  })

  test.afterAll(async () => {
    await cerrarSesion(page)
    await page.close()
  })

  test('no ve las pestañas de registro (solo valida y consulta)', async () => {
    await expect(page.getByText(/Perfil de Validación/)).toBeVisible()
    await expect(page.locator('#tab-alta-deposito')).toHaveCount(0)
    await expect(page.locator('#tab-nuevo-expediente')).toHaveCount(0)
  })

  test('la bandeja muestra la solicitud de alta pendiente de segundo control', async () => {
    await page.getByRole('tab', { name: /Bandeja Cuatro Ojos/ }).or(page.getByText('Bandeja Cuatro Ojos', { exact: true })).first().click()
    await expect(page.getByText('Bandeja de Validación Cuatro Ojos')).toBeVisible()
    const filtro = page.getByLabel('Mostrar solo revocaciones de asociación')
    if (await filtro.isChecked()) await filtro.uncheck()
    // Solo se comprueba que aparece; no se aprueba para no alterar los datos de demostración.
    await expect(page.getByText(DEMO.depositoPendiente).first()).toBeVisible()
  })
})
