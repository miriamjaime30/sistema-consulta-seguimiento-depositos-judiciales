// @vitest-environment node
import { describe, it, expect, afterAll } from 'vitest'
import { build } from 'vite'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { AVISO_ACADEMICO } from '../utils/avisoAcademico'

describe('Verificación de Seguridad en Build de Producción (Vite)', () => {
  const tempOutDir = fs.mkdtempSync(path.join(os.tmpdir(), 'scs-prod-build-'))

  afterAll(() => {
    fs.rmSync(tempOutDir, { recursive: true, force: true })
  })

  it('el bundle de producción no debe contener credenciales sintéticas, contraseñas ni código dev de autocompletado', async () => {
    const projectRoot = path.resolve(__dirname, '../..')

    await build({
      root: projectRoot,
      mode: 'production',
      logLevel: 'silent',
      build: {
        outDir: tempOutDir,
        emptyOutDir: true,
      },
    })

    const collectedTexts: string[] = []
    const walk = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const fullPath = path.join(dir, entry.name)
        if (entry.isDirectory()) {
          walk(fullPath)
        } else if (/\.(js|html|css)$/i.test(entry.name)) {
          collectedTexts.push(fs.readFileSync(fullPath, 'utf-8'))
        }
      }
    }
    walk(tempOutDir)

    const bundleContent = collectedTexts.join('\n')
    expect(bundleContent.length).toBeGreaterThan(1000)

    const forbiddenPatterns = [
      'Judicial#2026!',
      'Admin#2026!',
      'Credenciales Sintéticas',
      'Asistencia de Evaluación Local',
      'dev-eval-access-panel',
      'operador.judicial',
      'admin.general',
      '@pj.ayacucho.gob.pe',
      'Ver Expediente #120501',
    ]

    for (const pattern of forbiddenPatterns) {
      expect(bundleContent).not.toContain(pattern)
    }

    // Despliegue público de demostración: sin escudo ni atribución institucional, con aviso y sin indexación.
    const forbiddenInstitutionalPatterns = [
      'logo-pj',
      'Escudo Oficial',
      'Poder Judicial del Perú',
      'PODER JUDICIAL DEL PERÚ',
      'Corte Superior de Justicia',
    ]
    for (const pattern of forbiddenInstitutionalPatterns) {
      expect(bundleContent).not.toContain(pattern)
    }
    expect(fs.existsSync(path.join(tempOutDir, 'assets', 'logo-pj.png'))).toBe(false)

    const builtFiles: string[] = []
    const listAll = (dir: string) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const fullPath = path.join(dir, entry.name)
        if (entry.isDirectory()) listAll(fullPath)
        else builtFiles.push(entry.name)
      }
    }
    listAll(tempOutDir)
    expect(builtFiles.filter((name) => /\.(png|jpe?g|gif|webp)$/i.test(name))).toEqual([])

    expect(bundleContent).toContain(AVISO_ACADEMICO)
    const indexHtml = fs.readFileSync(path.join(tempOutDir, 'index.html'), 'utf-8')
    expect(indexHtml).toMatch(/<meta name="robots" content="noindex, nofollow"/)
  }, 30000)
})
