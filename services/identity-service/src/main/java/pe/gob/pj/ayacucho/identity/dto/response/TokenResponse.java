package pe.gob.pj.ayacucho.identity.dto.response;

/**
 * Objeto de transferencia de datos (DTO) de respuesta con los tokens emitidos.
 * <p>
 * Conforme a DT-07, design.md §4.1 y TASK-ID-08.
 *
 * @param accessToken  Token de acceso JWT firmado con RS256 (15 min)
 * @param refreshToken Token de refresco criptográfico de 64 caracteres hex
 * @param tokenType    Tipo de token ("Bearer")
 * @param expiresIn    Segundos de validez del access token (900 s)
 */
public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn
) {
    public TokenResponse(String accessToken, String refreshToken) {
        this(accessToken, refreshToken, "Bearer", 900L);
    }
}
