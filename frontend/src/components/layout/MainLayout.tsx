import React from 'react'
import { Header } from './Header'
import { Footer } from './Footer'

export interface MainLayoutProps {
  children: React.ReactNode
}

export const MainLayout: React.FC<MainLayoutProps> = ({ children }) => {
  return (
    <div style={{ minHeight: '100vh', display: 'flex', flexDirection: 'column' }}>
      <Header />
      <main style={{ flex: 1, paddingBlock: '2rem' }}>
        <div className="container">
          {children}
        </div>
      </main>
      <Footer />
    </div>
  )
}
