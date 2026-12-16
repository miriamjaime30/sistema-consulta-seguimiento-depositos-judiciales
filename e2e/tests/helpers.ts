import { expect, type Page } from '@playwright/test'

export type Rol = 'JUDICIAL' | 'VALIDADOR' | 'BENEFICIARIO'

const USUARIOS_POR_DEFECTO: Record<Rol, string> = {
  JUDICIAL: 'demo_judicial',
  VALIDADOR: 'demo_validador',
  BENEFICIARIO: 'demo_beneficiario',
}

export function credenciales(rol: Rol): { usuario: string; clave: string } {
  const usuario = process.env[`E2E_${rol}_USER`] ?? USUARIOS_POR_DEFECTO[rol]
  const clave = process.env[`E2E_${rol}_PASSWORD`]
  if (!clave) throw new Error(`Falta la variable de entorno E2E_${rol}_PASSWORD`)
  return { usuario, clave }
}

export function hayCredenciales(rol: Rol): boolean {
  return Boolean(process.env[`E2E_${rol}_PASSWORD`])
}

/** Inicia sesión por la pantalla de login, igual que un usuario real. */
export async function iniciarSesion(page: Page, rol: Rol): Promise<void> {
  const { usuario, clave } = credenciales(rol)
  await page.goto('/login')
  await page.locator('#login-username').fill(usuario)
  await page.locator('#login-password').fill(clave)
  await page.getByRole('button', { name: 'Iniciar sesión' }).click()
  await expect(page).not.toHaveURL(/\/login/)
}

/** Cierra sesión para revocar el refresh token en el backend. */
export async function cerrarSesion(page: Page): Promise<void> {
  const salir = page.getByRole('button', { name: 'Salir' }).or(page.getByRole('link', { name: 'Salir' }))
  if (await salir.first().isVisible().catch(() => false)) {
    await salir.first().click()
  }
}

/** Datos sintéticos de demostración cargados en el entorno desplegado. */
export const DEMO = {
  expedienteAlimentos: '00125-2025-0-0501-JR-FA-01',
  expedienteCivil: '00912-2024-0-0501-JR-CI-01',
  depositoAprobado: 'DJ-2025-000101',
  depositoCivil: 'DJ-2025-000201',
  depositoPendiente: 'DJ-2025-000197',
  depositoObservado: 'DJ-2025-000240',
}
