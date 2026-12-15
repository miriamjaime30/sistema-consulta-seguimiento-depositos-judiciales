import React from 'react'
import { useLocation } from 'react-router-dom'
import { Header } from './Header'
import { Footer } from './Footer'
import { AvisoAcademico } from './AvisoAcademico'

export interface MainLayoutProps {
  children: React.ReactNode
}

/**
 * Rutas con presentación inmersiva (rediseño visual, etapa 2). Comparación exacta del pathname:
 * no hay coincidencia por prefijo, de modo que `/login/x` o `/portal` no entran.
 * Solo cambia la presentación del contenedor principal; el montaje de Header, Footer,
 * `<main>` y el enlace de salto es idéntico en todas las rutas.
 * El ancho completo se activa únicamente cuando la página lo solicita con `.pj-bleed`
 * (ver `.pj-shell--immersive` en styles/index.css); sin esa clase el aspecto no cambia.
 */
const RUTAS_INMERSIVAS: ReadonlySet<string> = new Set([
  '/',
  '/login',
  '/recuperar-contrasena',
  '/restablecer-contrasena',
])

export const MainLayout: React.FC<MainLayoutProps> = ({ children }) => {
  const { pathname } = useLocation()
  const inmersiva = RUTAS_INMERSIVAS.has(pathname)

  return (
    <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>
      <a href="#main-content" className="visually-hidden skip-link">
        Saltar al contenido principal
      </a>
      {/* Aviso obligatorio del despliegue de demostración: visible en todas las rutas, con o sin sesión. */}
      <AvisoAcademico />
      <Header />
      {/* El relleno vertical (2rem) pasa de estilo en línea a la clase `.pj-main`, con el mismo valor,
          para que el modo inmersivo pueda anularlo: un estilo en línea no puede sobrescribirse desde CSS. */}
      <main
        id="main-content"
        tabIndex={-1}
        className={inmersiva ? 'pj-main pj-shell--immersive' : 'pj-main'}
        style={{ flex: 1, outline: 'none' }}
      >
        <div className="container">
          {children}
        </div>
      </main>
      <Footer />
    </div>
  )
}
