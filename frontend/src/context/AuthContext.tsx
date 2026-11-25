import React, { createContext, useContext, useEffect, useState, useMemo, useCallback, useRef } from 'react'
import { LoginRequest, UserPrincipal } from '../types/auth.types'
import { authService } from '../services/auth.service'
import { apiClient } from '../services/api.client'

interface AuthContextType {
  user: UserPrincipal | null
  isAuthenticated: boolean
  loading: boolean
  sessionExpiredNotice: boolean
  sessionErrorNotice: string | null
  clearSessionExpiredNotice: () => void
  login: (credentials: LoginRequest) => Promise<void>
  logout: () => void
  hasRole: (role: string) => boolean
  hasAuthority: (authority: string) => boolean
  hasAnyAuthority: (authorities: string[]) => boolean
}

const AuthContext = createContext<AuthContextType | undefined>(undefined)

const MAX_TIMEOUT_MS = 2_147_483_647

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserPrincipal | null>(() => authService.getCurrentUser())
  const [loading, setLoading] = useState<boolean>(
    () => !authService.getCurrentUser() && authService.hasRefreshToken()
  )
  const [sessionExpiredNotice, setSessionExpiredNotice] = useState<boolean>(false)
  const [sessionErrorNotice, setSessionErrorNotice] = useState<string | null>(null)
  const isManualLogoutRef = useRef<boolean>(false)

  const syncSessionFromStorage = useCallback(() => {
    const currentUser = authService.getCurrentUser()
    setUser(currentUser)
    return currentUser
  }, [])

  const recoverOrExpireSession = useCallback(
    async (isActiveCheck?: () => boolean): Promise<void> => {
      if (isManualLogoutRef.current) {
        return
      }
      if (!authService.hasRefreshToken()) {
        authService.clearLocalSession()
        if (!isActiveCheck || isActiveCheck()) {
          setUser(null)
          setSessionExpiredNotice(true)
          setSessionErrorNotice(null)
        }
        return
      }

      try {
        const refreshed = await authService.refreshSession()
        const decoded = authService.decodeToken(refreshed.accessToken)
        if (!decoded || authService.isExpired(decoded)) {
          authService.clearLocalSession()
          if (!isActiveCheck || isActiveCheck()) {
            setUser(null)
            setSessionExpiredNotice(true)
            setSessionErrorNotice(null)
          }
          return
        }
        if (!isActiveCheck || isActiveCheck()) {
          setSessionExpiredNotice(false)
          setSessionErrorNotice(null)
          setUser(decoded)
        }
      } catch (err) {
        // Ante rechazo de auth (400/401/403/423), notifyUnauthorized ya limpió storage y activó sessionExpiredNotice.
        // Ante error transitorio de infraestructura (ej. 503 o red), preservamos refreshToken sin bucle ni falso "Sesión Expirada".
        if (!authService.hasRefreshToken()) {
          if (!isActiveCheck || isActiveCheck()) {
            setUser(null)
            setSessionExpiredNotice(true)
            setSessionErrorNotice(null)
          }
        } else if (!isActiveCheck || isActiveCheck()) {
          setUser(null)
          setSessionExpiredNotice(false)
          setSessionErrorNotice(
            err instanceof Error && err.message
              ? err.message
              : 'El servicio de autenticación no se encuentra disponible temporalmente.'
          )
        }
      }
    },
    []
  )

  // Suscribirse a respuestas 401 / refresh del API Gateway e intentar recuperación silenciosa al recargar página
  useEffect(() => {
    let active = true

    const unsubscribeUnauthorized = apiClient.onUnauthorized(() => {
      if (isManualLogoutRef.current) {
        return
      }
      setUser(null)
      setSessionErrorNotice(null)
      setSessionExpiredNotice(true)
    })

    const unsubscribeRefreshed = apiClient.onTokenRefreshed(() => {
      setSessionExpiredNotice(false)
      setSessionErrorNotice(null)
      syncSessionFromStorage()
    })

    const existingUser = authService.getCurrentUser()
    if (existingUser) {
      setUser(existingUser)
      setLoading(false)
    } else if (authService.hasRefreshToken()) {
      void recoverOrExpireSession(() => active).finally(() => {
        if (active) {
          setLoading(false)
        }
      })
    } else {
      setLoading(false)
    }

    return () => {
      active = false
      unsubscribeUnauthorized()
      unsubscribeRefreshed()
    }
  }, [syncSessionFromStorage, recoverOrExpireSession])

  // Vigilar expiración temporal automática del token (exp) y reactivación de pestaña sin borrar refreshToken válido
  useEffect(() => {
    if (!user) return

    let active = true

    const handleVisibilityOrFocus = () => {
      if (!authService.getCurrentUser()) {
        void recoverOrExpireSession(() => active)
      }
    }

    if (typeof user.exp === 'number' && Number.isFinite(user.exp)) {
      const remainingMs = user.exp * 1000 - Date.now()
      if (remainingMs <= 0) {
        void recoverOrExpireSession(() => active)
        return () => {
          active = false
        }
      }

      const timeoutId = window.setTimeout(() => {
        void recoverOrExpireSession(() => active)
      }, Math.min(remainingMs + 250, MAX_TIMEOUT_MS))

      window.addEventListener('focus', handleVisibilityOrFocus)
      document.addEventListener('visibilitychange', handleVisibilityOrFocus)

      return () => {
        active = false
        window.clearTimeout(timeoutId)
        window.removeEventListener('focus', handleVisibilityOrFocus)
        document.removeEventListener('visibilitychange', handleVisibilityOrFocus)
      }
    }

    return () => {
      active = false
    }
  }, [user, recoverOrExpireSession])

  const login = useCallback(async (credentials: LoginRequest) => {
    isManualLogoutRef.current = false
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
      setSessionErrorNotice(null)
      setUser(decodedUser)
    } finally {
      setLoading(false)
    }
  }, [])

  const logout = useCallback(() => {
    isManualLogoutRef.current = true
    authService.logout()
    setSessionExpiredNotice(false)
    setSessionErrorNotice(null)
    setUser(null)
    window.setTimeout(() => {
      isManualLogoutRef.current = false
    }, 0)
  }, [])

  const clearSessionExpiredNotice = useCallback(() => {
    setSessionExpiredNotice(false)
    setSessionErrorNotice(null)
  }, [])

  const hasRole = useCallback(
    (role: string) => authService.hasRole(user, role),
    [user]
  )

  const hasAuthority = useCallback(
    (authority: string) => authService.hasAuthority(user, authority),
    [user]
  )

  const hasAnyAuthority = useCallback(
    (authorities: string[]) => authService.hasAnyAuthority(user, authorities),
    [user]
  )

  const value = useMemo<AuthContextType>(
    () => ({
      user,
      isAuthenticated: user !== null,
      loading,
      sessionExpiredNotice,
      sessionErrorNotice,
      clearSessionExpiredNotice,
      login,
      logout,
      hasRole,
      hasAuthority,
      hasAnyAuthority,
    }),
    [user, loading, sessionExpiredNotice, sessionErrorNotice, clearSessionExpiredNotice, login, logout, hasRole, hasAuthority, hasAnyAuthority]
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
