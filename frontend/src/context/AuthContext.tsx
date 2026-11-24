import React, { createContext, useContext, useEffect, useState, useMemo, useCallback } from 'react'
import { LoginRequest, UserPrincipal } from '../types/auth.types'
import { authService } from '../services/auth.service'

interface AuthContextType {
  user: UserPrincipal | null
  isAuthenticated: boolean
  loading: boolean
  login: (credentials: LoginRequest) => Promise<void>
  logout: () => void
  hasRole: (role: string) => boolean
  hasAuthority: (authority: string) => boolean
}

const AuthContext = createContext<AuthContextType | undefined>(undefined)

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<UserPrincipal | null>(null)
  const [loading, setLoading] = useState<boolean>(true)

  useEffect(() => {
    // Restaurar usuario al iniciar desde sessionStorage si el token sigue vigente
    const currentUser = authService.getCurrentUser()
    setUser(currentUser)
    setLoading(false)
  }, [])

  const login = useCallback(async (credentials: LoginRequest) => {
    setLoading(true)
    try {
      const response = await authService.login(credentials)
      const decodedUser = authService.decodeToken(response.accessToken)
      setUser(decodedUser)
    } finally {
      setLoading(false)
    }
  }, [])

  const logout = useCallback(() => {
    authService.logout()
    setUser(null)
  }, [])

  const hasRole = useCallback((role: string) => {
    return authService.hasRole(user, role)
  }, [user])

  const hasAuthority = useCallback((authority: string) => {
    return authService.hasAuthority(user, authority)
  }, [user])

  const value = useMemo<AuthContextType>(() => ({
    user,
    isAuthenticated: user !== null,
    loading,
    login,
    logout,
    hasRole,
    hasAuthority,
  }), [user, loading, login, logout, hasRole, hasAuthority])

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export const useAuth = (): AuthContextType => {
  const context = useContext(AuthContext)
  if (!context) {
    throw new Error('useAuth debe ser utilizado dentro de un AuthProvider')
  }
  return context
}
