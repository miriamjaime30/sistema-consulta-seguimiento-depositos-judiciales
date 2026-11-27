import React from 'react'
import { Routes, Route } from 'react-router-dom'
import { HomePage } from '../pages/HomePage'
import { ConsultaPage } from '../pages/ConsultaPage'
import { LoginPage } from '../pages/LoginPage'
import { ForgotPasswordPage } from '../pages/ForgotPasswordPage'
import { ResetPasswordPage } from '../pages/ResetPasswordPage'
import { JudicialAreaPage } from '../pages/JudicialAreaPage'
import { AdminAreaPage } from '../pages/AdminAreaPage'
import { BeneficiaryHomePage } from '../pages/portal/BeneficiaryHomePage'
import { MisExpedientesPage } from '../pages/portal/MisExpedientesPage'
import { MiExpedienteDetailPage } from '../pages/portal/MiExpedienteDetailPage'
import { MisDepositosPage } from '../pages/portal/MisDepositosPage'
import { MiDepositoDetailPage } from '../pages/portal/MiDepositoDetailPage'
import { BeneficiaryProfilePage } from '../pages/portal/BeneficiaryProfilePage'
import { NotFoundPage } from '../pages/NotFoundPage'
import { ProtectedRoute } from './ProtectedRoute'

export const AppRoutes: React.FC = () => {
  return (
    <Routes>
      {/* Inicio informativo ciudadano y acceso institucional */}
      <Route path="/" element={<HomePage />} />
      <Route path="/login" element={<LoginPage />} />
      <Route path="/recuperar-contrasena" element={<ForgotPasswordPage />} />
      <Route path="/restablecer-contrasena" element={<ResetPasswordPage />} />

      {/* Portal autónomo del beneficiario (Bloque A) */}
      <Route
        path="/portal"
        element={
          <ProtectedRoute requiredRole="BENEFICIARIO">
            <BeneficiaryHomePage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/expedientes"
        element={
          <ProtectedRoute
            requiredRole="BENEFICIARIO"
            requiredAuthority="BENEFICIARIO_EXPEDIENTE_CONSULTAR"
          >
            <MisExpedientesPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/expedientes/:id"
        element={
          <ProtectedRoute
            requiredRole="BENEFICIARIO"
            requiredAuthority="BENEFICIARIO_EXPEDIENTE_CONSULTAR"
          >
            <MiExpedienteDetailPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/depositos"
        element={
          <ProtectedRoute
            requiredRole="BENEFICIARIO"
            requiredAuthority="BENEFICIARIO_DEPOSITO_CONSULTAR"
          >
            <MisDepositosPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/depositos/:id"
        element={
          <ProtectedRoute
            requiredRole="BENEFICIARIO"
            requiredAuthority="BENEFICIARIO_DEPOSITO_CONSULTAR"
          >
            <MiDepositoDetailPage />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/depositos/:id/historial"
        element={
          <ProtectedRoute
            requiredRole="BENEFICIARIO"
            requiredAuthority="BENEFICIARIO_DEPOSITO_CONSULTAR"
          >
            <MiDepositoDetailPage initialSection="historial" />
          </ProtectedRoute>
        }
      />
      <Route
        path="/portal/perfil"
        element={
          <ProtectedRoute requiredRole="BENEFICIARIO">
            <BeneficiaryProfilePage />
          </ProtectedRoute>
        }
      />

      {/* Consulta y trazabilidad: si no hay sesión muestra vista informativa; con sesión aplica REPORTE_CONSULTAR */}
      <Route path="/seguimiento" element={<ConsultaPage />} />

      {/* Área judicial: requiere rol operativo/validador y al menos un permiso granular judicial */}
      <Route
        path="/judicial"
        element={
          <ProtectedRoute
            requiredRole={['PERSONAL_JUDICIAL', 'PERSONAL_VALIDADOR']}
            requiredAuthority={[
              'EXPEDIENTE_CONSULTAR',
              'DEPOSITO_REGISTRAR',
              'DEPOSITO_VALIDAR',
              'ASOCIACION_CONSULTAR',
              'ASOCIACION_REVOCAR_SOLICITAR',
              'ASOCIACION_REVOCAR_VALIDAR',
            ]}
          >
            <JudicialAreaPage />
          </ProtectedRoute>
        }
      />

      {/* Área administrativa: requiere ADMINISTRADOR (sin permisos automáticos de reportes judiciales) */}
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
