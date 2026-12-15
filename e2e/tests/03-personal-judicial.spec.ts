import { expect, test, type Page } from '@playwright/test'
import { cerrarSesion, DEMO, hayCredenciales, iniciarSesion } from './helpers'

test.describe.configure({ mode: 'serial' })

test.describe('Área judicial: personal judicial', () => {
  test.skip(!hayCredenciales('JUDICIAL'), 'Sin credenciales E2E del personal judicial')
  let page: Page

  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage()
    await iniciarSesion(page, 'JUDICIAL')
    await page.goto('/judicial')
  })

  test.afterAll(async () => {
    await cerrarSesion(page)
    await page.close()
  })

  test('ve las pestañas de registro que le corresponden', async () => {
    await expect(page.getByText('Gestión Jurisdiccional y Depósitos')).toBeVisible()
    await expect(page.locator('#tab-nuevo-expediente')).toBeVisible()
    await expect(page.locator('#tab-alta-deposito')).toBeVisible()
    await expect(page.getByRole('tab', { name: /Bandeja Cuatro Ojos/ })).toHaveCount(0)
  })

  test('consulta un expediente por su número oficial', async () => {
    await page.locator('#tab-consultar').click()
    await page.locator('#search-exp-id').fill(DEMO.expedienteAlimentos)
    await page.getByRole('button', { name: 'Consultar en Despacho' }).click()
    await expect(page.getByText('Alimentos').first()).toBeVisible()
    await expect(page.getByText(DEMO.expedienteAlimentos).first()).toBeVisible()
  })

  test('consulta un depósito aprobado', async () => {
    await page.locator('#search-dep-id').fill(DEMO.depositoAprobado)
    await page.getByRole('button', { name: 'Consultar Depósito' }).click()
    await expect(page.getByText(`N° Depósito: ${DEMO.depositoAprobado}`)).toBeVisible()
    await expect(page.getByText('Pedro Luis Rojas Mendoza')).toBeVisible()
  })
})
