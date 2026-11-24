import React from 'react'
import { Routes, Route } from 'react-router-dom'
import { HomePage } from '../pages/HomePage'
import { ConsultaPage } from '../pages/ConsultaPage'
import { LoginPage } from '../pages/LoginPage'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { AdminAreaPage } from '../pages/AdminAreaPage'
import { NotFoundPage } from '../pages/NotFoundPage'
import { ProtectedRoute } from './ProtectedRoute'

export const AppRoutes: React.FC = () => {
  return (
    <Routes>
      {/* Rutas públicas */}
      <Route path="/" element={<HomePage />} />
      <Route path="/seguimiento" element={<ConsultaPage />} />
      <Route path="/login" element={<LoginPage />} />

      {/* Área judicial: requiere PERSONAL_JUDICIAL o PERSONAL_VALIDADOR */}
      <Route
        path="/judicial"
        element={
          <ProtectedRoute requiredRole={['PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR']}>
            <JudicialAreaPage />
          </ProtectedRoute>
        }
      />

      {/* Área administrativa: requiere ADMINISTRADOR */}
      <Route
        path="/admin"
        element={
          <ProtectedRoute requiredRole="ADMINISTRADOR">
            <AdminAreaPage />
          </ProtectedRoute>
        }
      />

      {/* 404 No Encontrado */}
      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  )
}
