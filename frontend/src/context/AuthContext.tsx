import React, { createContext, useContext, useEffect, useState, useMemo, useCallback } from 'react'
import { LoginRequest, UserPrincipal } from '../types/auth.types'
import { authService } from '../services/auth.service'
import { apiClient } from '../services/api.client'

interface AuthContextType {
  user: UserPrincipal | null
  isAuthenticated: boolean
  loading: boolean
  sessionExpiredNotice: boolean
  clearSessionExpiredNotice: () => void
  login: (credentials: LoginRequest) => Promise<void>
  logout: () => void
  hasRole: (role: string) => boolean
  hasAuthority: (authority: string) => boolean
}

const AuthContext = createContext<AuthContextType | undefined>(undefined)

const MAX_TIMEOUT_MS = 2_147_483_647

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserPrincipal | null>(null)
  const [loading, setLoading] = useState<boolean>(true)
  const [sessionExpiredNotice, setSessionExpiredNotice] = useState<boolean>(false)

  const syncSessionFromStorage = useCallback(() => {
    const currentUser = authService.getCurrentUser()
    setUser(currentUser)
    return currentUser
  }, [])

  // Restaurar usuario al iniciar y suscribirse a respuestas 401 / refresh del API Gateway
  useEffect(() => {
    syncSessionFromStorage()
    setLoading(false)

    const unsubscribeUnauthorized = apiClient.onUnauthorized(() => {
      authService.clearLocalSession()
      setUser(null)
      setSessionExpiredNotice(true)
    })

    const unsubscribeRefreshed = apiClient.onTokenRefreshed(() => {
      setSessionExpiredNotice(false)
      syncSessionFromStorage()
    })

    return () => {
      unsubscribeUnauthorized()
      unsubscribeRefreshed()
    }
  }, [syncSessionFromStorage])

  // Vigilar expiración temporal automática del token (exp) y reactivación de pestaña
  useEffect(() => {
    if (!user) return

    const handleSessionExpiry = () => {
      authService.clearLocalSession()
      setUser(null)
      setSessionExpiredNotice(true)
    }

    if (typeof user.exp === 'number' && Number.isFinite(user.exp)) {
      const remainingMs = user.exp * 1000 - Date.now()
      if (remainingMs <= 0) {
        handleSessionExpiry()
        return
      }
      const timeoutId = window.setTimeout(
        handleSessionExpiry,
        Math.min(remainingMs + 250, MAX_TIMEOUT_MS)
      )

      const handleVisibilityOrFocus = () => {
        if (!authService.getCurrentUser()) {
          setUser(null)
          setSessionExpiredNotice(true)
        }
      }

      window.addEventListener('focus', handleVisibilityOrFocus)
      document.addEventListener('visibilitychange', handleVisibilityOrFocus)

      return () => {
        window.clearTimeout(timeoutId)
        window.removeEventListener('focus', handleVisibilityOrFocus)
        document.removeEventListener('visibilitychange', handleVisibilityOrFocus)
      }
    }
  }, [user])

  const login = useCallback(async (credentials: LoginRequest) => {
    setLoading(true)
    try {
      const response = await authService.login(credentials)
      const decodedUser = authService.decodeToken(response.accessToken)
      if (!decodedUser || authService.isExpired(decodedUser)) {
        authService.clearLocalSession()
        setUser(null)
        throw new Error('El token recibido del servicio de identidad no es válido o ya expiró.')
      }
      setSessionExpiredNotice(false)
      setUser(decodedUser)
    } finally {
      setLoading(false)
    }
  }, [])

  const logout = useCallback(() => {
    authService.logout()
    setSessionExpiredNotice(false)
    setUser(null)
  }, [])

  const clearSessionExpiredNotice = useCallback(() => {
    setSessionExpiredNotice(false)
  }, [])

  const hasRole = useCallback(
    (role: string) => authService.hasRole(user, role),
    [user]
  )

  const hasAuthority = useCallback(
    (authority: string) => authService.hasAuthority(user, authority),
    [user]
  )

  const value = useMemo<AuthContextType>(
    () => ({
      user,
      isAuthenticated: user !== null,
      loading,
      sessionExpiredNotice,
      clearSessionExpiredNotice,
      login,
      logout,
      hasRole,
      hasAuthority,
    }),
    [user, loading, sessionExpiredNotice, clearSessionExpiredNotice, login, logout, hasRole, hasAuthority]
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export const useAuth = (): AuthContextType => {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth debe ser utilizado dentro de un AuthProvider')
  }
  return context
}
