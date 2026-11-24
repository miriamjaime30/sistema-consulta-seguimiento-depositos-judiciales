import React from 'react'
import { Header } from './Header'
import { Footer } from './Footer'

export interface MainLayoutProps {
  children: React.ReactNode
}

export const MainLayout: React.FC<MainLayoutProps> = ({ children }) => {
  return (
    <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>
      <a href="#main-content" className="visually-hidden skip-link">
        Saltar al contenido principal
      </a>
      <Header />
      <main id="main-content" tabIndex={-1} style={{ flex: 1, paddingBlock: '2rem', outline: 'none' }}>
        <div className="container">
          {children}
        </div>
      </main>
      <Footer />
    </div>
  )
}
