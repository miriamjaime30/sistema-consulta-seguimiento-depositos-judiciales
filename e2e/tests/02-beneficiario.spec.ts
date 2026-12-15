import { expect, test, type Page } from '@playwright/test'
import { cerrarSesion, DEMO, hayCredenciales, iniciarSesion } from './helpers'

test.describe.configure({ mode: 'serial' })

test.describe('Portal del beneficiario', () => {
  test.skip(!hayCredenciales('BENEFICIARIO'), 'Sin credenciales E2E del beneficiario')
  let page: Page

  test.beforeAll(async ({ browser }) => {
    page = await browser.newPage()
    await iniciarSesion(page, 'BENEFICIARIO')
  })

  test.afterAll(async () => {
    await cerrarSesion(page)
    await page.close()
  })

  test('el inicio muestra el resumen de sus expedientes y depósitos', async () => {
    await expect(page).toHaveURL(/\/portal/)
    await expect(page.getByText(/Bienvenido/)).toBeVisible()
    await expect(page.getByText('Expedientes Vinculados', { exact: true })).toBeVisible()
    await expect(page.getByText('Depósitos Publicados', { exact: true })).toBeVisible()
    await expect(page.getByText(`Depósito ${DEMO.depositoCivil}`)).toBeVisible()
  })

  test('lista sus depósitos y permite filtrar por expediente', async () => {
    await page.getByRole('link', { name: 'Mis Depósitos' }).first().click()
    await expect(page).toHaveURL(/\/portal\/depositos/)
    const tabla = page.getByRole('table')
    await expect(tabla.getByText(DEMO.depositoAprobado)).toBeVisible()
    await expect(tabla.getByText(DEMO.depositoCivil)).toBeVisible()

    await page.getByLabel('Expediente').selectOption(DEMO.expedienteAlimentos)
    await expect(tabla.getByText(DEMO.depositoCivil)).toHaveCount(0)
    await expect(tabla.getByText(DEMO.depositoAprobado)).toBeVisible()
  })

  test('abre el detalle de un depósito', async () => {
    await page.goto('/portal/depositos')
    const fila = page.getByRole('row').filter({ hasText: DEMO.depositoCivil })
    await fila.getByRole('link').or(fila.getByRole('button')).first().click()
    await expect(page).toHaveURL(/\/portal\/depositos\/\d+/)
    await expect(page.getByText(DEMO.depositoCivil).first()).toBeVisible()
    await expect(page.getByText(/4,500\.00/).first()).toBeVisible()
  })

  test('lista sus expedientes vinculados', async () => {
    await page.goto('/portal/expedientes')
    await expect(page.getByText(DEMO.expedienteAlimentos).first()).toBeVisible()
    await expect(page.getByText(DEMO.expedienteCivil).first()).toBeVisible()
  })

  test('no puede entrar al área judicial (control de acceso por rol)', async () => {
    await page.goto('/judicial')
    await expect(page.getByText('Gestión Jurisdiccional y Depósitos')).toHaveCount(0)
  })
})
