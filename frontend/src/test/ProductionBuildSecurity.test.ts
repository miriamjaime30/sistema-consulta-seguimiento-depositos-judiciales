// @vitest-environment node
import { describe, it, expect, afterAll } from 'vitest'
import { build } from 'vite'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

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

    const builtLogoPath = path.join(tempOutDir, 'assets', 'logo-pj.png')
    expect(fs.existsSync(builtLogoPath)).toBe(true)
    const builtLogoStats = fs.statSync(builtLogoPath)
    expect(builtLogoStats.size).toBeGreaterThan(10000)
  }, 30000)
})
