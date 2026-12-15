import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { AuthProvider } from '../context/AuthContext'
import { AppRoutes } from '../routes/AppRoutes'
import { authService } from '../services/auth.service'
import { PortalErrorAlert } from '../components/portal/PortalErrorAlert'

const TECNICO =
  /HTTP|\b[1-5]\d{2}\b|Gateway|identity|-service|JWT|token|Forbidden|Unauthorized|PERSONAL_|BENEFICIARIO_|ADMINISTRADOR|_CONSULTAR/i

const renderEn = (ruta: string) =>
  render(
    <MemoryRouter initialEntries={[ruta]}>
      <AuthProvider>
        <AppRoutes />
      </AuthProvider>
    </MemoryRouter>
  )

const respuestaJson = (status: number, cuerpo: unknown) =>
  new Response(JSON.stringify(cuerpo), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json' },
  })

describe('TASK-91 U3: inicio de sesión, sesión y recuperación', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    sessionStorage.clear()
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    sessionStorage.clear()
    vi.restoreAllMocks()
  })

  const enviarLogin = () => {
    fireEvent.change(screen.getByLabelText(/Usuario o correo electrónico/i), { target: { value: 'usuario.prueba' } })
    fireEvent.change(screen.getByLabelText(/^Contraseña/i), { target: { value: 'ClaveDePrueba#1' } })
    fireEvent.click(screen.getByRole('button', { name: 'Iniciar sesión' }))
  }

  it('un 401 al iniciar sesión indica datos incorrectos y nunca «sesión expirada»', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue(
      respuestaJson(401, { status: 401, title: 'Unauthorized', detail: 'Bad credentials (identity-service)' })
    ) as typeof fetch
    const { container } = renderEn('/login')

    enviarLogin()

    const alerta = await screen.findByRole('alert')
    expect(alerta).toHaveTextContent('Usuario o contraseña incorrectos. Verifique sus datos e inténtelo nuevamente.')
    expect(container.textContent).not.toMatch(/expirad/i)
    expect(alerta.textContent ?? '').not.toMatch(TECNICO)
  })

  it('sin respuesta del servidor muestra el error de conexión estándar sin culpar al usuario', async () => {
    globalThis.fetch = vi.fn().mockRejectedValue(new TypeError('Failed to fetch')) as typeof fetch
    renderEn('/login')

    enviarLogin()

    const alerta = await screen.findByRole('alert')
    expect(alerta).toHaveTextContent('No se pudo conectar con el sistema. Inténtelo nuevamente.')
    expect(alerta.textContent ?? '').not.toMatch(/internet|Failed to fetch|Gateway/i)
  })

  it('un 403 al iniciar sesión no afirma que la cuenta exista ni que esté inactiva', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue(
      respuestaJson(403, { status: 403, title: 'Cuenta inactiva', detail: 'La cuenta de usuario se encuentra inactiva.' })
    ) as typeof fetch
    renderEn('/login')

    enviarLogin()

    const alerta = await screen.findByRole('alert')
    expect(alerta).toHaveTextContent(
      'No es posible iniciar sesión en este momento. Si el problema continúa, comuníquese con la administración del sistema.'
    )
    expect(alerta.textContent ?? '').not.toMatch(/inactiva|deshabilitada|su cuenta|no existe|registrad/i)
    expect(alerta.textContent ?? '').not.toMatch(TECNICO)
  })

  it('la recuperación no promete envío de correos ni entrega automática del código', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue(respuestaJson(202, { mensaje: 'Recibirá instrucciones por correo.' })) as typeof fetch
    const { container } = renderEn('/recuperar-contrasena')
    const PROMESA = /recibirá|le enviaremos|se envió|se ha enviado|le llegará|revise su (correo|bandeja)/i

    expect(container.textContent ?? '').not.toMatch(PROMESA)
    expect(screen.getByText(/no se envía automáticamente por correo/i)).toBeInTheDocument()

    fireEvent.change(screen.getByLabelText(/Correo electrónico registrado/i), { target: { value: 'persona@example.test' } })
    fireEvent.click(screen.getByRole('button', { name: /Solicitar Recuperación/i }))
    await screen.findByText('Solicitud registrada')

    expect(container.textContent ?? '').not.toMatch(PROMESA)
    expect(screen.getByText(/comuníquese con los canales de atención de la Corte/i)).toBeInTheDocument()
  })

  it('la interfaz de inicio de sesión no muestra nombres de servicios ni términos técnicos', () => {
    const { container } = renderEn('/login')

    expect(screen.getByLabelText(/Usuario o correo electrónico/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Iniciar sesión' })).toBeInTheDocument()
    expect(container.textContent ?? '').not.toMatch(TECNICO)
  })

  it('una sesión vencida sin posibilidad de renovación muestra exactamente el aviso de sesión expirada', async () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '55555555-5555-4555-8555-555555555555',
      username: 'beneficiario.prueba',
      correo: 'beneficiario.prueba@example.test',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) - 60,
    })
    globalThis.fetch = vi.fn() as typeof fetch

    renderEn('/portal')

    await waitFor(() => {
      expect(screen.getByText('Sesión expirada')).toBeInTheDocument()
    })
    expect(screen.getByText('Su sesión ha expirado. Inicie sesión nuevamente.')).toBeInTheDocument()
    expect(screen.queryByText(/No se pudo validar su sesión/i)).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Acceso Institucional' })).toBeInTheDocument()
  })

  it('la recuperación muestra la misma respuesta para un correo registrado y para uno no registrado', async () => {
    // Aunque el servidor devolviera textos distintos, la interfaz no debe permitir distinguirlos.
    globalThis.fetch = vi
      .fn()
      .mockResolvedValueOnce(respuestaJson(202, { mensaje: 'Cuenta encontrada: se envió el código.' }))
      .mockResolvedValueOnce(respuestaJson(202, { mensaje: 'No existe una cuenta con ese correo.' })) as typeof fetch

    const leerRespuesta = async (correo: string) => {
      const vista = renderEn('/recuperar-contrasena')
      fireEvent.change(screen.getByLabelText(/Correo electrónico registrado/i), { target: { value: correo } })
      fireEvent.click(screen.getByRole('button', { name: /Solicitar Recuperación/i }))
      await screen.findByText('Solicitud registrada')
      const texto = vista.container.textContent ?? ''
      vista.unmount()
      return texto
    }

    const registrado = await leerRespuesta('registrado@example.test')
    const noRegistrado = await leerRespuesta('no-registrado@example.test')

    expect(registrado).toBe(noRegistrado)
    expect(registrado).toMatch(/no confirmamos si el correo está registrado/i)
    expect(registrado).not.toMatch(/Cuenta encontrada|No existe una cuenta|HTTP|202|token|identity/i)
  })

  it('el restablecimiento usa «código de recuperación» en pantalla y conserva el contrato token/newPassword', async () => {
    const codigo = 'CODIGO-DE-PRUEBA-NO-CREDENCIAL'
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }))
    globalThis.fetch = fetchMock as typeof fetch

    const { container } = renderEn(`/restablecer-contrasena?token=${codigo}`)

    expect((screen.getByLabelText(/Código de recuperación/i) as HTMLInputElement).value).toBe(codigo)
    expect(screen.getByLabelText(/Código de recuperación/i)).toHaveAttribute('name', 'token')
    expect(container.textContent ?? '').not.toMatch(/token/i)

    fireEvent.change(screen.getByLabelText(/^Nueva contraseña/i), { target: { value: 'NuevaClave#2026' } })
    fireEvent.change(screen.getByLabelText(/Confirmar nueva contraseña/i), { target: { value: 'NuevaClave#2026' } })
    fireEvent.click(screen.getByRole('button', { name: /Confirmar Nueva Contraseña/i }))

    await screen.findByText(/Su contraseña se actualizó correctamente/i)
    const [url, opciones] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(String(url)).toMatch(/\/api\/v1\/auth\/password-recovery\/confirm$/)
    expect(opciones.method).toBe('POST')
    expect(JSON.parse(String(opciones.body))).toEqual({ token: codigo, newPassword: 'NuevaClave#2026' })
  })
})

describe('TASK-91 U4: acceso protegido y errores', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('acceso denegado por ruta no revela rol, permisos, usuario ni códigos y ofrece volver al inicio', () => {
    vi.spyOn(authService, 'getCurrentUser').mockReturnValue({
      id: '66666666-6666-4666-8666-666666666666',
      username: 'beneficiario.prueba',
      correo: 'beneficiario.prueba@example.test',
      roles: ['BENEFICIARIO'],
      authorities: ['BENEFICIARIO_EXPEDIENTE_CONSULTAR'],
      exp: Math.floor(Date.now() / 1000) + 900,
    })

    renderEn('/judicial')

    const alerta = screen.getByRole('alert')
    expect(alerta).toHaveTextContent('Acceso no autorizado')
    expect(alerta).toHaveTextContent('Su cuenta no tiene autorización para acceder a esta sección.')
    expect(alerta.textContent ?? '').not.toMatch(TECNICO)
    expect(alerta).not.toHaveTextContent('beneficiario.prueba')
    expect(screen.getByRole('link', { name: 'Volver al inicio' })).toHaveAttribute('href', '/')
  })

  it('una ruta inexistente muestra «Página no encontrada» sin códigos técnicos', () => {
    const { container } = renderEn('/ruta-que-no-existe')

    expect(screen.getByRole('heading', { level: 1, name: 'Página no encontrada' })).toBeInTheDocument()
    expect(container.textContent ?? '').not.toMatch(/HTTP|404|servicio/i)
    expect(screen.getByRole('link', { name: /Volver al Inicio/i })).toHaveAttribute('href', '/')
  })

  const renderAlerta = (status: number | undefined, message: string) =>
    render(
      <MemoryRouter>
        <PortalErrorAlert status={status} message={message} onRetry={() => {}} />
      </MemoryRouter>
    )

  it('PortalErrorAlert diferencia acceso denegado sin mostrar el detalle técnico recibido', () => {
    renderAlerta(403, 'Forbidden: falta BENEFICIARIO_DEPOSITO_CONSULTAR (judicial-service)')

    const alerta = screen.getByRole('alert')
    expect(alerta).toHaveTextContent('Acceso no autorizado')
    expect(alerta).toHaveTextContent(/Su cuenta no tiene autorización/)
    expect(alerta.textContent ?? '').not.toMatch(TECNICO)
    expect(screen.queryByRole('button', { name: /Reintentar/i })).not.toBeInTheDocument()
  })

  it('PortalErrorAlert conserva el mensaje contextual de la página para un recurso inexistente', () => {
    renderAlerta(404, 'El expediente solicitado no existe o no cuenta con una asociación activa para su usuario.')

    const alerta = screen.getByRole('alert')
    expect(alerta).toHaveTextContent('Información no encontrada')
    expect(alerta).toHaveTextContent('El expediente solicitado no existe o no cuenta con una asociación activa para su usuario.')
    expect(alerta.textContent ?? '').not.toMatch(/HTTP|404/)
  })

  it('PortalErrorAlert presenta el fallo de conexión sin culpar a la conexión del usuario', () => {
    renderAlerta(0, 'TypeError: Failed to fetch')

    const alerta = screen.getByRole('alert')
    expect(alerta).toHaveTextContent('No se pudo conectar con el sistema. Inténtelo nuevamente.')
    expect(alerta.textContent ?? '').not.toMatch(/internet|Failed to fetch|TypeError/i)
    expect(screen.getByRole('button', { name: /Reintentar/i })).toBeInTheDocument()
  })

  it('PortalErrorAlert ante un 401 pide iniciar sesión sin afirmar que la sesión expiró', () => {
    // Un 401 también llega tras una renovación correcta o si la sesión se cerró durante la renovación.
    const { unmount } = renderAlerta(401, 'HTTP error 401 Unauthorized')
    expect(screen.getByRole('alert')).toHaveTextContent('Inicio de sesión requerido')
    expect(screen.getByRole('alert')).toHaveTextContent('Debe iniciar sesión para continuar.')
    expect(screen.getByRole('alert').textContent ?? '').not.toMatch(/expir|venci/i)
    expect(screen.getByRole('alert').textContent ?? '').not.toMatch(TECNICO)
    unmount()

    renderAlerta(500, 'HTTP error 500 Internal Server Error')
    expect(screen.getByRole('alert')).toHaveTextContent('Se produjo un error en el sistema. Inténtelo nuevamente más tarde.')
    expect(screen.getByRole('alert').textContent ?? '').not.toMatch(TECNICO)
  })
})
