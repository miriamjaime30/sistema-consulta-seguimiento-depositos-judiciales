package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jwt.JWTClaimsSet;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;

import java.util.UUID;

/**
 * Contrato de servicio para la emisión, rotación, revocación y validación de tokens de acceso y refresco.
 * <p>
 * Responsabilidades (DT-07, TASK-ID-08):
 * <ul>
 *   <li>Emisión de Access Tokens JWT firmados asimétricamente con RS256 y expiración fija de 15 minutos (900 s).</li>
 *   <li>Emisión de Refresh Tokens criptográficamente seguros de 64 caracteres hexadecimales (persistencia exclusiva de hash SHA-256).</li>
 *   <li>Rotación estricta en cada uso con persistencia de relación 'reemplazado_por'.</li>
 *   <li>Detección de reutilización maliciosa con revocación masiva de sesiones en PostgreSQL.</li>
 *   <li>Revocación explícita individual y global por usuario.</li>
 *   <li>Validación utilitaria de Access Tokens mediante las claves públicas expuestas por {@link RsaKeyProvider}.</li>
 * </ul>
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.2, §3.3</a>
 */
public interface TokenService {

    /**
     * Emite un nuevo par de credenciales (Access Token JWT de 15 min y Refresh Token) para el usuario autenticado.
     *
     * @param usuario   usuario autenticado del dominio judicial
     * @param ipAddress dirección IP del cliente (opcional para trazabilidad)
     * @param userAgent User-Agent del cliente (opcional para trazabilidad)
     * @return {@link TokenResponse} con el nuevo par de tokens y tiempo de expiración
     */
    TokenResponse generateTokens(Usuario usuario, String ipAddress, String userAgent);

    /**
     * Rota de forma atómica un Refresh Token presentado, invalidando el anterior y emitiendo un nuevo par de tokens.
     * <p>
     * Aplica bloqueo pesimista a nivel de fila y detección estricta de reutilización maliciosa (CA-03.2).
     *
     * @param rawRefreshToken token de refresco en texto plano presentado por el cliente
     * @param ipAddress       dirección IP del cliente solicitante
     * @param userAgent       User-Agent del cliente solicitante
     * @return {@link TokenResponse} con el nuevo par de tokens
     * @throws pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException si el token ya estaba revocado (reúso)
     * @throws pe.gob.pj.ayacucho.identity.exception.InvalidTokenException     si el token no existe o está expirado
     */
    TokenResponse rotateTokens(String rawRefreshToken, String ipAddress, String userAgent);

    /**
     * Revoca un Refresh Token individual, marcándolo como revocado en PostgreSQL.
     *
     * @param rawRefreshToken token de refresco en texto plano a revocar
     */
    void revokeToken(String rawRefreshToken);

    /**
     * Revoca un Refresh Token individual verificando previamente que pertenezca al usuario autenticado
     * (TASK-RBAC-02 §2.5). Si el token existe y pertenece a otro usuario, lanza
     * {@link org.springframework.security.access.AccessDeniedException} sin revocarlo.
     *
     * @param rawRefreshToken token de refresco en texto plano a revocar
     * @param actorUserId     identificador UUID del usuario autenticado que solicita el cierre de sesión
     */
    void revokeTokenForUser(String rawRefreshToken, UUID actorUserId);

    /**
     * Revoca un Refresh Token individual verificando previamente su titularidad y registrando
     * la dirección IP de origen en la auditoría de identidad (RF-38).
     *
     * @param rawRefreshToken token de refresco en texto plano a revocar
     * @param actorUserId     identificador UUID del usuario autenticado que solicita el cierre de sesión
     * @param ipAddress       dirección IP origen de la solicitud
     */
    default void revokeTokenForUser(String rawRefreshToken, UUID actorUserId, String ipAddress) {
        revokeTokenForUser(rawRefreshToken, actorUserId);
    }

    /**
     * Revoca de forma inmediata todas las sesiones activas de un usuario en la tabla relacional.
     *
     * @param usuarioId identificador UUID del usuario
     */
    void revokeAllUserTokens(UUID usuarioId);

    /**
     * Valida criptográficamente la firma RS256 de un Access Token mediante la clave pública correspondiente
     * al identificador 'kid' del encabezado JOSE, verifica su emisor, expiración y claims obligatorios,
     * y retorna el conjunto de claims decodificado.
     *
     * @param accessToken token JWT en formato compacto
     * @return {@link JWTClaimsSet} conjunto de claims validados
     * @throws pe.gob.pj.ayacucho.identity.exception.InvalidTokenException si el token es inválido, expiró o su firma falló
     */
    JWTClaimsSet validateAndParseAccessToken(String accessToken);
}
