import React, { createContext, useContext, useEffect, useState, useMemo, useCallback, useRef } from 'react'
import { LoginRequest, UserPrincipal } from '../types/auth.types'
import { authService } from '../services/auth.service'
import { apiClient, type UnauthorizedReason } from '../services/api.client'
import { ApiError } from '../types/api.types'
import { MENSAJE_SESION_NO_VALIDADA, MENSAJE_SIN_CONEXION, mensajeErrorEstandar } from '../utils/etiquetasUI'

interface AuthContextType {
  user: UserPrincipal | null
  isAuthenticated: boolean
  loading: boolean
  isManualLogout: boolean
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

/** Fallo transitorio al renovar: se informa la causa (conexión o disponibilidad) sin hablar de vencimiento. */
const mensajeFalloTransitorio = (err: unknown): string => {
  if (err instanceof ApiError) {
    if (err.status === 0) return MENSAJE_SIN_CONEXION
    if (err.status >= 500) return mensajeErrorEstandar(err.status)
  }
  return MENSAJE_SESION_NO_VALIDADA
}

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserPrincipal | null>(() => authService.getCurrentUser())
  const [loading, setLoading] = useState<boolean>(
    () => !authService.getCurrentUser() && authService.hasRefreshToken()
  )
  const [sessionExpiredNotice, setSessionExpiredNotice] = useState<boolean>(false)
  const [sessionErrorNotice, setSessionErrorNotice] = useState<string | null>(null)
  const [isManualLogout, setIsManualLogout] = useState<boolean>(false)
  const isManualLogoutRef = useRef<boolean>(false)
  // Cambia con cada inicio o cierre de sesión: descarta resultados de renovaciones de una sesión anterior.
  const sessionGenerationRef = useRef<number>(0)
  // Cuenta las invalidaciones clasificadas por el cliente API (onUnauthorized).
  const unauthorizedCountRef = useRef<number>(0)

  const applyUnauthorizedReason = useCallback((reason: UnauthorizedReason) => {
    setUser(null)
    if (reason === 'sesion-expirada') {
      setSessionErrorNotice(null)
      setSessionExpiredNotice(true)
    } else {
      setSessionExpiredNotice(false)
      setSessionErrorNotice(MENSAJE_SESION_NO_VALIDADA)
    }
  }, [])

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
        // Solo se llega aquí cuando el token de acceso venció (temporizador de exp o token retirado por vencido)
        // y no hay forma de renovarlo: hay evidencia de vencimiento.
        authService.clearLocalSession()
        if (!isActiveCheck || isActiveCheck()) {
          setUser(null)
          setSessionExpiredNotice(true)
          setSessionErrorNotice(null)
        }
        return
      }

      const generation = sessionGenerationRef.current
      const unauthorizedCountAtStart = unauthorizedCountRef.current

      try {
        const refreshed = await authService.refreshSession()
        if (generation !== sessionGenerationRef.current) {
          return
        }
        const decoded = authService.decodeToken(refreshed.accessToken)
        if (!decoded || authService.isExpired(decoded)) {
          // Un token recién emitido que no puede usarse no demuestra que la sesión haya vencido.
          authService.clearLocalSession()
          if (!isActiveCheck || isActiveCheck()) {
            setUser(null)
            setSessionExpiredNotice(false)
            setSessionErrorNotice(MENSAJE_SESION_NO_VALIDADA)
          }
          return
        }
        if (!isActiveCheck || isActiveCheck()) {
          setSessionExpiredNotice(false)
          setSessionErrorNotice(null)
          setUser(decoded)
        }
      } catch (err) {
        // Cierre manual (o nuevo inicio de sesión) durante la renovación: no se muestra ningún aviso.
        if (generation !== sessionGenerationRef.current || isManualLogoutRef.current) {
          return
        }
        // Ante rechazo de auth (400/401/403/423), notifyUnauthorized ya limpió storage y el oyente
        // clasificó el motivo; no se sobrescribe esa clasificación.
        // Ante error transitorio de infraestructura (ej. 503 o red), preservamos refreshToken sin bucle.
        if (!authService.hasRefreshToken()) {
          if (!isActiveCheck || isActiveCheck()) {
            setUser(null)
            if (unauthorizedCountRef.current === unauthorizedCountAtStart) {
              setSessionExpiredNotice(false)
              setSessionErrorNotice(MENSAJE_SESION_NO_VALIDADA)
            }
          }
        } else if (!isActiveCheck || isActiveCheck()) {
          setUser(null)
          setSessionExpiredNotice(false)
          setSessionErrorNotice(mensajeFalloTransitorio(err))
        }
      }
    },
    []
  )

  // Suscribirse a respuestas 401 / refresh del API Gateway e intentar recuperación silenciosa al recargar página
  useEffect(() => {
    let active = true

    const unsubscribeUnauthorized = apiClient.onUnauthorized((reason) => {
      if (isManualLogoutRef.current) {
        return
      }
      unauthorizedCountRef.current += 1
      applyUnauthorizedReason(reason)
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
  }, [syncSessionFromStorage, recoverOrExpireSession, applyUnauthorizedReason])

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
    sessionGenerationRef.current += 1
    isManualLogoutRef.current = false
    setIsManualLogout(false)
    setLoading(true)
    try {
      const response = await authService.login(credentials)
      const decodedUser = authService.decodeToken(response.accessToken)
      if (!decodedUser || authService.isExpired(decodedUser)) {
        authService.clearLocalSession()
        setUser(null)
        throw new Error(MENSAJE_SESION_NO_VALIDADA)
      }
      setSessionExpiredNotice(false)
      setSessionErrorNotice(null)
      setUser(decodedUser)
    } finally {
      setLoading(false)
    }
  }, [])

  const logout = useCallback(() => {
    sessionGenerationRef.current += 1
    isManualLogoutRef.current = true
    setIsManualLogout(true)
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
      isManualLogout,
      sessionExpiredNotice,
      sessionErrorNotice,
      clearSessionExpiredNotice,
      login,
      logout,
      hasRole,
      hasAuthority,
      hasAnyAuthority,
    }),
    [user, loading, isManualLogout, sessionExpiredNotice, sessionErrorNotice, clearSessionExpiredNotice, login, logout, hasRole, hasAuthority, hasAnyAuthority]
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
