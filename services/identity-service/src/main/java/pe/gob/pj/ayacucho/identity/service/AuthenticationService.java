package pe.gob.pj.ayacucho.identity.service;

import pe.gob.pj.ayacucho.identity.dto.request.LoginRequest;
import pe.gob.pj.ayacucho.identity.dto.request.LogoutRequest;
import pe.gob.pj.ayacucho.identity.dto.request.RefreshTokenRequest;
import pe.gob.pj.ayacucho.identity.dto.response.LoginResponse;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;

/**
 * Contrato de aplicación para el flujo de autenticación, renovación y cierre de sesión
 * de usuarios internos del sistema judicial (TASK-ID-11, RF-01, RF-02, RF-03, OBS-04).
 */
public interface AuthenticationService {

    /**
     * Autentica a un usuario interno mediante su {@code username} o {@code correo} y contraseña,
     * aplicando protección distribuida contra fuerza bruta en Redis bajo política Fail-Closed.
     *
     * @param request   credenciales de inicio de sesión validadas
     * @param ipAddress dirección IP de origen del cliente (opcional para trazabilidad del refresh token)
     * @param userAgent encabezado User-Agent del cliente (opcional para trazabilidad del refresh token)
     * @return {@link LoginResponse} con el par de tokens emitidos y el resumen canónico del usuario
     */
    LoginResponse login(LoginRequest request, String ipAddress, String userAgent);

    /**
     * Rota un Refresh Token vigente en PostgreSQL y emite un nuevo par de tokens,
     * sin depender de Redis ni invocar el servicio de protección contra fuerza bruta.
     *
     * @param request   solicitud con el Refresh Token presentado
     * @param ipAddress dirección IP de origen del cliente
     * @param userAgent encabezado User-Agent del cliente
     * @return {@link TokenResponse} con el nuevo Access Token RS256 y Refresh Token rotado
     */
    TokenResponse refresh(RefreshTokenRequest request, String ipAddress, String userAgent);

    /**
     * Revoca un Refresh Token activo marcándolo como revocado de forma duradera en PostgreSQL,
     * sin depender de Redis ni invocar el servicio de protección contra fuerza bruta.
     *
     * @param request solicitud con el Refresh Token a revocar
     */
    void logout(LogoutRequest request);
}
