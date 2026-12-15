import React from 'react'
import fs from 'node:fs'
import path from 'node:path'
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor, act } from '@testing-library/react'
import { MemoryRouter, Routes, Route, useLocation } from 'react-router-dom'
import { Header } from '../components/layout/Header'
import { Footer } from '../components/layout/Footer'
import { LoginPage } from '../pages/LoginPage'
import { AuthProvider } from '../context/AuthContext'

const mockJsonResponse = (status: number, body: unknown): Response =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })

const createSyntheticJwt = (payload: Record<string, unknown>): string => {
  const encode = (obj: Record<string, unknown>) =>
    btoa(JSON.stringify(obj)).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
  return `${encode({ alg: 'RS256', typ: 'JWT' })}.${encode(payload)}.synthetic-sig`
}

const LocationDisplay: React.FC = () => {
  const location = useLocation()
  return (
    <div>
      <span data-testid="current-pathname">{location.pathname}</span>
      <span data-testid="current-search">{location.search}</span>
    </div>
  )
}

describe('VERIFY-02: Logotipo Institucional y Formulario de Acceso', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
  })

  it('el archivo oficial logo-pj.png existe en public/assets y tiene cabecera PNG válida', () => {
    const logoPath = path.resolve(__dirname, '../../public/assets/logo-pj.png')
    expect(fs.existsSync(logoPath)).toBe(true)

    const bytes = fs.readFileSync(logoPath)
    expect(bytes.length).toBeGreaterThan(10000)
    // Cabecera mágica PNG: 89 50 4E 47 0D 0A 1A 0A
    expect(Array.from(bytes.subarray(0, 8))).toEqual([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])
  })

  it('Header, LoginPage y Footer renderizan /assets/logo-pj.png conservando proporción y sin filtros CSS', () => {
    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <Header />
          <LoginPage />
          <Footer />
        </AuthProvider>
      </MemoryRouter>
    )

    const headerSlot = screen.getByTestId('institutional-logo-slot')
    const headerImg = headerSlot.querySelector('img')
    expect(headerImg).not.toBeNull()
    expect(headerImg?.getAttribute('src')).toBe('/assets/logo-pj.png')
    expect(headerImg?.style.width).toBe('auto')
    expect(headerImg?.style.height).toBe('auto')
    expect(headerImg?.style.objectFit).toBe('contain')
    expect(headerImg?.style.filter).toBe('')
    expect(screen.queryByTestId('institutional-logo-fallback')).toBeNull()

    const loginSlot = screen.getByTestId('login-logo-slot')
    const loginImg = loginSlot.querySelector('img')
    expect(loginImg).not.toBeNull()
    expect(loginImg?.getAttribute('src')).toBe('/assets/logo-pj.png')
    expect(loginImg?.style.width).toBe('auto')
    expect(loginImg?.style.height).toBe('auto')
    expect(loginImg?.style.objectFit).toBe('contain')
    expect(loginImg?.style.filter).toBe('')
    expect(loginSlot.querySelector('svg')).toBeNull()

    const footerImg = screen.getByTestId('footer-logo-img')
    expect(footerImg.getAttribute('src')).toBe('/assets/logo-pj.png')
    expect(footerImg.style.width).toBe('auto')
    expect(footerImg.style.height).toBe('auto')
    expect(footerImg.style.objectFit).toBe('contain')
    expect(footerImg.style.filter).toBe('')
  })

  it('conserva atributos de formulario y accesibilidad esperados', () => {
    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>
    )

    const userInput = screen.getByLabelText(/Usuario o correo electrónico/i) as HTMLInputElement
    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement
    const form = userInput.closest('form')

    expect(form).not.toBeNull()
    expect(form?.getAttribute('action')).toBe('/api/v1/auth/login')
    expect(form?.getAttribute('method')).toBe('POST')

    expect(userInput.required).toBe(true)
    expect(userInput.getAttribute('autocomplete')).toBe('username')
    expect(userInput.getAttribute('enterkeyhint')).toBe('next')

    expect(passInput.required).toBe(true)
    expect(passInput.getAttribute('autocomplete')).toBe('current-password')
    expect(passInput.getAttribute('enterkeyhint')).toBe('done')

    const toggleBtn = screen.getByRole('button', { name: /Ver contraseña/i })
    expect(toggleBtn.getAttribute('aria-pressed')).toBe('false')
  })

  it('envío por botón cancela la navegación tradicional, persiste sesión y redirige a la ruta destino', async () => {
    const fakeToken = createSyntheticJwt({
      sub: 'evaluador.scs',
      userId: 'usr-100',
      roles: ['ROLE_PERSONAL_JUDICIAL'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 3600,
    })

    const fetchMock = vi.fn().mockResolvedValue(
      mockJsonResponse(200, {
        accessToken: fakeToken,
        refreshToken: 'refresh-synthetic-token',
        tokenType: 'Bearer',
        expiresIn: 3600,
        user: {
          id: 'usr-100',
          username: 'evaluador.scs',
          nombres: 'Evaluador',
          apellidos: 'Institucional',
          correo: 'evaluador@example.invalid',
          roles: ['PERSONAL_JUDICIAL'],
        },
      })
    )
    globalThis.fetch = fetchMock

    const consoleSpy = vi.spyOn(console, 'log').mockImplementation(() => {})
    const consoleErrSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const secretPass = 'ClavePrueba!987'

    render(
      <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: { pathname: '/judicial' } } }]}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/judicial" element={<LocationDisplay />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    const userInput = screen.getByLabelText(/Usuario o correo electrónico/i) as HTMLInputElement
    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement

    // Capturar en document (burbujeo posterior a la delegación de eventos de React 19)
    const submitDefaultPrevented: boolean[] = []
    const onDocSubmit = (e: Event) => {
      submitDefaultPrevented.push(e.defaultPrevented)
    }
    document.addEventListener('submit', onDocSubmit)

    try {
      fireEvent.change(userInput, { target: { value: '  evaluador.scs  ' } })
      fireEvent.change(passInput, { target: { value: secretPass } })
      fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

      await waitFor(() => {
        expect(screen.getByTestId('current-pathname')).toHaveTextContent('/judicial')
      })

      expect(submitDefaultPrevented).toEqual([true])
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(String(fetchMock.mock.calls[0][0])).toContain('/api/v1/auth/login')
      expect(fetchMock.mock.calls[0][1]).toEqual(
        expect.objectContaining({
          method: 'POST',
          body: JSON.stringify({ username: 'evaluador.scs', password: secretPass }),
        })
      )
      expect(Object.values(sessionStorage)).toContain(fakeToken)
      expect(screen.getByTestId('current-search').textContent).toBe('')
    } finally {
      document.removeEventListener('submit', onDocSubmit)
    }

    const logged = [...consoleSpy.mock.calls, ...consoleErrSpy.mock.calls].flat().join(' ')
    expect(logged).not.toContain(secretPass)
    expect(logged).not.toContain(fakeToken)
  })

  it('envío mediante tecla Enter/requestSubmit ejecuta autenticación JS sin navegación tradicional', async () => {
    const fakeToken = createSyntheticJwt({
      sub: 'operador.enter',
      userId: 'usr-101',
      roles: ['ROLE_ADMINISTRADOR'],
      authorities: ['REPORTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 3600,
    })

    const fetchMock = vi.fn().mockResolvedValue(
      mockJsonResponse(200, {
        accessToken: fakeToken,
        refreshToken: 'refresh-enter',
        tokenType: 'Bearer',
        expiresIn: 3600,
      })
    )
    globalThis.fetch = fetchMock

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/" element={<LocationDisplay />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>
    )

    const userInput = screen.getByLabelText(/Usuario o correo electrónico/i) as HTMLInputElement
    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement
    const submitBtn = screen.getByRole('button', { name: 'Iniciar sesión' }) as HTMLButtonElement
    const form = userInput.closest('form')!

    const preventedStates: boolean[] = []
    const onDocSubmit = (e: Event) => {
      preventedStates.push(e.defaultPrevented)
    }
    document.addEventListener('submit', onDocSubmit)

    try {
      fireEvent.change(userInput, { target: { value: 'operador.enter' } })
      fireEvent.change(passInput, { target: { value: 'EnterKeyPass#12' } })
      fireEvent.keyDown(passInput, { key: 'Enter', code: 'Enter' })
      await act(async () => {
        form.requestSubmit(submitBtn)
      })

      await waitFor(() => {
        expect(screen.getByTestId('current-pathname')).toHaveTextContent('/')
      })

      expect(preventedStates).toEqual([true])
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(Object.values(sessionStorage)).toContain(fakeToken)
    } finally {
      document.removeEventListener('submit', onDocSubmit)
    }
  })

  it('validación impide enviar formulario con campos vacíos o solo espacios en blanco', async () => {
    const fetchMock = vi.fn()
    globalThis.fetch = fetchMock

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>
    )

    const userInput = screen.getByLabelText(/Usuario o correo electrónico/i) as HTMLInputElement
    const passInput = screen.getByLabelText(/^Contraseña/i) as HTMLInputElement
    const form = userInput.closest('form')!

    // Campos vacíos fallan restricción HTML required
    expect(form.checkValidity()).toBe(false)
    expect(userInput.validity.valueMissing).toBe(true)
    expect(passInput.validity.valueMissing).toBe(true)

    // Usuario solo espacios dispara validación React tras e.preventDefault() sin invocar fetch
    fireEvent.change(userInput, { target: { value: '    ' } })
    fireEvent.change(passInput, { target: { value: 'Algo123' } })
    fireEvent.submit(form)

    await waitFor(() => {
      expect(screen.getByRole('alert')).toHaveTextContent(
        'Ingrese su usuario y su contraseña.'
      )
    })
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it.each([
    [401, 'Usuario o contraseña incorrectos. Verifique sus datos e inténtelo nuevamente.'],
    [423, 'Su cuenta está bloqueada temporalmente por varios intentos fallidos. Inténtelo nuevamente más tarde.'],
    [403, 'No es posible iniciar sesión en este momento. Si el problema continúa, comuníquese con la administración del sistema.'],
    [503, 'El sistema no está disponible en este momento. Inténtelo más tarde.'],
  ])('muestra alerta institucional ante HTTP %i sin filtrar contraseña en alerta o consola', async (status, expectedMessage) => {
    const fetchMock = vi.fn().mockResolvedValue(
      mockJsonResponse(status, { status, detail: 'Acceso rechazado' })
    )
    globalThis.fetch = fetchMock

    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const errSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const secret = 'SecretoNoFiltrado#99'

    render(
      <MemoryRouter initialEntries={['/login']}>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </MemoryRouter>
    )

    fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), {
      target: { value: 'usuario.prueba' },
    })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), {
      target: { value: secret },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))

    const alertEl = await screen.findByRole('alert')
    expect(alertEl).toHaveTextContent(expectedMessage)
    expect(alertEl).not.toHaveTextContent(/HTTP|\b\d{3}\b|Gateway|identity|servicio de autenticación|Acceso rechazado/i)
    expect(alertEl.textContent).not.toContain(secret)
    expect(sessionStorage.length).toBe(0)

    const logs = [...warnSpy.mock.calls, ...errSpy.mock.calls].flat().join(' ')
    expect(logs).not.toContain(secret)
  })
})
