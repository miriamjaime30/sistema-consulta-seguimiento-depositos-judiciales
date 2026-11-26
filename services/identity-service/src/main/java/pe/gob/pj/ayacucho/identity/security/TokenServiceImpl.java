package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.config.JwtProperties;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.RefreshToken;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.service.AuditoriaIdentityService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Implementación de {@link TokenService} responsable de la emisión, rotación,
 * revocación y verificación criptográfica de tokens (DT-07, TASK-ID-08).
 * <p>
 * Reglas de seguridad aplicadas:
 * <ul>
 *   <li>Firma asimétrica exclusiva con algoritmo RS256.</li>
 *   <li>Expiración inmutable de Access Token en exactamente 900 segundos (15 min).</li>
 *   <li>Refresh Tokens aleatorios criptográficos de 32 bytes (64 caracteres hex en minúsculas).</li>
 *   <li>Persistencia exclusiva del hash SHA-256 en PostgreSQL (el token plano nunca se persiste).</li>
 *   <li>Rotación atómica con bloqueo pesimista de fila (SELECT ... FOR UPDATE) en PostgreSQL.</li>
 *   <li>Detección de reutilización maliciosa con revocación masiva automática de sesiones (CA-03.2).</li>
 *   <li>Política transaccional {@code noRollbackFor} para persistir revocaciones ante excepciones de seguridad.</li>
 *   <li>Prohibición estricta de registrar tokens planos, hashes, contraseñas o secretos en logs.</li>
 * </ul>
 */
@Service
@EnableConfigurationProperties(JwtProperties.class)
public class TokenServiceImpl implements TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenServiceImpl.class);

    /** Expiración fija e inmutable del Access Token en segundos conforme a DT-07. */
    public static final int ACCESS_TOKEN_EXPIRATION_SECONDS = 900;

    /** Cantidad de bytes aleatorios para el Refresh Token (32 bytes = 64 caracteres hex). */
    private static final int REFRESH_TOKEN_BYTE_LENGTH = 32;

    private static final String TOKEN_TYPE = "Bearer";

    private final RefreshTokenRepository refreshTokenRepository;
    private final RsaKeyProvider rsaKeyProvider;
    private final JwtProperties jwtProperties;
    private final AuditoriaIdentityService auditoriaIdentityService;
    private final Clock clock;
    private final SecureRandom secureRandom;

    @Autowired
    public TokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            RsaKeyProvider rsaKeyProvider,
            JwtProperties jwtProperties,
            AuditoriaIdentityService auditoriaIdentityService,
            @Autowired(required = false) Clock clock) {
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository, "refreshTokenRepository no puede ser nulo");
        this.rsaKeyProvider = Objects.requireNonNull(rsaKeyProvider, "rsaKeyProvider no puede ser nulo");
        this.jwtProperties = Objects.requireNonNull(jwtProperties, "jwtProperties no puede ser nulo");
        this.auditoriaIdentityService = Objects.requireNonNull(auditoriaIdentityService, "auditoriaIdentityService no puede ser nulo");
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.secureRandom = new SecureRandom();
    }

    /**
     * Constructor de compatibilidad para pruebas unitarias sin {@link AuditoriaIdentityService}.
     */
    public TokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            RsaKeyProvider rsaKeyProvider,
            JwtProperties jwtProperties,
            Clock clock) {
        this(refreshTokenRepository, rsaKeyProvider, jwtProperties, null, clock, new SecureRandom());
    }

    /**
     * Constructor para pruebas que permite inyectar reloj y generador aleatorio controlados.
     */
    public TokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            RsaKeyProvider rsaKeyProvider,
            JwtProperties jwtProperties,
            Clock clock,
            SecureRandom secureRandom) {
        this(refreshTokenRepository, rsaKeyProvider, jwtProperties, null, clock, secureRandom);
    }

    public TokenServiceImpl(
            RefreshTokenRepository refreshTokenRepository,
            RsaKeyProvider rsaKeyProvider,
            JwtProperties jwtProperties,
            AuditoriaIdentityService auditoriaIdentityService,
            Clock clock,
            SecureRandom secureRandom) {
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository, "refreshTokenRepository no puede ser nulo");
        this.rsaKeyProvider = Objects.requireNonNull(rsaKeyProvider, "rsaKeyProvider no puede ser nulo");
        this.jwtProperties = Objects.requireNonNull(jwtProperties, "jwtProperties no puede ser nulo");
        this.auditoriaIdentityService = auditoriaIdentityService;
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom no puede ser nulo");
    }

    @Override
    @Transactional
    public TokenResponse generateTokens(Usuario usuario, String ipAddress, String userAgent) {
        if (usuario == null) {
            throw new IllegalArgumentException("El usuario no puede ser nulo");
        }
        if (usuario.getIdUsuario() == null) {
            throw new IllegalArgumentException("El usuario debe tener un identificador asignado");
        }
        if (!usuario.isEstado()) {
            throw new InvalidTokenException("No se pueden emitir tokens para un usuario inactivo");
        }

        Instant now = clock.instant();

        // 1. Emitir Access Token JWT RS256
        String accessToken = createAccessToken(usuario, now);

        // 2. Emitir Refresh Token criptográfico seguro
        String rawRefreshToken = generateSecureRandomHex(REFRESH_TOKEN_BYTE_LENGTH);
        String tokenHash = hashSha256(rawRefreshToken);
        Instant expiraEn = now.plus(jwtProperties.getRefreshTokenExpirationDays(), ChronoUnit.DAYS);

        RefreshToken refreshToken = new RefreshToken(usuario, tokenHash, expiraEn, ipAddress, userAgent);
        RefreshToken savedRefreshToken = refreshTokenRepository.save(refreshToken);

        int rolesCount = usuario.getRoles() != null ? usuario.getRoles().size() : 0;
        auditRequired(
                usuario.getIdUsuario(),
                usuario.getUsername(),
                "LOGIN_EXITOSO",
                "sesion",
                usuario.getIdUsuario().toString(),
                Map.of(
                        "metodo", "password",
                        "rolesCount", rolesCount,
                        "tokenId", savedRefreshToken != null && savedRefreshToken.getIdRefreshToken() != null
                                ? savedRefreshToken.getIdRefreshToken().toString()
                                : "N/A"
                ),
                ipAddress
        );

        return new TokenResponse(accessToken, rawRefreshToken, TOKEN_TYPE, ACCESS_TOKEN_EXPIRATION_SECONDS);
    }

    @Override
    @Transactional(noRollbackFor = {TokenCompromisedException.class, InvalidTokenException.class})
    public TokenResponse rotateTokens(String rawRefreshToken, String ipAddress, String userAgent) {
        if (rawRefreshToken == null || rawRefreshToken.trim().isEmpty()) {
            throw new InvalidTokenException("El refresh token no puede ser nulo ni estar vacío");
        }

        String presentedHash = hashSha256(rawRefreshToken.trim());

        // Bloqueo pesimista de fila en PostgreSQL para evitar carreras concurrentes
        Optional<RefreshToken> optToken = refreshTokenRepository.findByTokenHashWithLock(presentedHash);
        if (optToken.isEmpty()) {
            throw new InvalidTokenException("Refresh token no encontrado o inválido");
        }

        RefreshToken tokenActual = optToken.get();

        // Detección de reutilización maliciosa (CA-03.2)
        if (tokenActual.isRevocado()) {
            UUID usuarioId = tokenActual.getUsuario() != null ? tokenActual.getUsuario().getIdUsuario() : null;
            String username = tokenActual.getUsuario() != null ? tokenActual.getUsuario().getUsername() : null;
            log.warn("Alerta de seguridad [CA-03.2]: Intento de reutilización de refresh token revocado. Usuario ID: {}. Revocando todas las sesiones activas.",
                    usuarioId != null ? usuarioId : "DESCONOCIDO");

            if (usuarioId != null) {
                refreshTokenRepository.revokeAllActiveTokensByUsuarioId(usuarioId);
            }
            auditIndependent(
                    usuarioId,
                    username,
                    "TOKEN_REUSO_COMPROMETIDO",
                    "sesion",
                    tokenActual.getIdRefreshToken() != null ? tokenActual.getIdRefreshToken().toString() : null,
                    Map.of("accion", "revocacion_masiva_sesiones"),
                    ipAddress
            );
            throw new TokenCompromisedException("Posible compromiso de sesión detectado por reutilización maliciosa de token. Todas las sesiones activas han sido revocadas.");
        }

        Instant now = clock.instant();

        // Verificación de expiración temporal (CA-03.3, H-MEN-01: expiraEn <= now)
        if (!tokenActual.getExpiraEn().isAfter(now)) {
            tokenActual.setRevocado(true);
            refreshTokenRepository.save(tokenActual);
            throw new InvalidTokenException("El refresh token ha expirado");
        }

        Usuario usuario = tokenActual.getUsuario();
        if (usuario == null || !usuario.isEstado()) {
            tokenActual.setRevocado(true);
            refreshTokenRepository.save(tokenActual);
            throw new InvalidTokenException("El usuario asociado al token no existe o se encuentra inactivo");
        }

        // Generación y persistencia del nuevo Refresh Token
        String nuevoRawRefreshToken = generateSecureRandomHex(REFRESH_TOKEN_BYTE_LENGTH);
        String nuevoTokenHash = hashSha256(nuevoRawRefreshToken);
        Instant nuevaExpiracion = now.plus(jwtProperties.getRefreshTokenExpirationDays(), ChronoUnit.DAYS);

        RefreshToken nuevoRefreshToken = new RefreshToken(usuario, nuevoTokenHash, nuevaExpiracion, ipAddress, userAgent);
        nuevoRefreshToken = refreshTokenRepository.save(nuevoRefreshToken);

        // Revocación y vinculación encadenada del token anterior (reemplazado_por)
        tokenActual.setRevocado(true);
        tokenActual.setReemplazadoPor(nuevoRefreshToken.getIdRefreshToken());
        refreshTokenRepository.save(tokenActual);

        auditRequired(
                usuario.getIdUsuario(),
                usuario.getUsername(),
                "TOKEN_RENOVADO",
                "sesion",
                nuevoRefreshToken.getIdRefreshToken() != null ? nuevoRefreshToken.getIdRefreshToken().toString() : null,
                Map.of(
                        "tokenAnteriorId", tokenActual.getIdRefreshToken() != null ? tokenActual.getIdRefreshToken().toString() : "N/A",
                        "tokenNuevoId", nuevoRefreshToken.getIdRefreshToken() != null ? nuevoRefreshToken.getIdRefreshToken().toString() : "N/A"
                ),
                ipAddress
        );

        // Emisión del nuevo Access Token
        String nuevoAccessToken = createAccessToken(usuario, now);

        return new TokenResponse(nuevoAccessToken, nuevoRawRefreshToken, TOKEN_TYPE, ACCESS_TOKEN_EXPIRATION_SECONDS);
    }

    @Override
    @Transactional
    public void revokeToken(String rawRefreshToken) {
        revokeRefreshToken(rawRefreshToken, null, null);
    }

    @Override
    @Transactional
    public void revokeTokenForUser(String rawRefreshToken, UUID actorUserId) {
        revokeTokenForUser(rawRefreshToken, actorUserId, null);
    }

    @Override
    @Transactional
    public void revokeTokenForUser(String rawRefreshToken, UUID actorUserId, String ipAddress) {
        if (actorUserId == null) {
            throw new IllegalArgumentException("El identificador del usuario autenticado no puede ser nulo");
        }
        revokeRefreshToken(rawRefreshToken, actorUserId, ipAddress);
    }

    private void revokeRefreshToken(String rawRefreshToken, UUID requiredOwnerId, String ipAddress) {
        if (rawRefreshToken == null || rawRefreshToken.trim().isEmpty()) {
            return;
        }
        String tokenHash = hashSha256(rawRefreshToken.trim());
        Optional<RefreshToken> optToken = refreshTokenRepository.findByTokenHash(tokenHash);
        optToken.ifPresent(token -> {
            UUID tokenOwnerId = token.getUsuario() != null ? token.getUsuario().getIdUsuario() : null;
            String tokenOwnerUsername = token.getUsuario() != null ? token.getUsuario().getUsername() : null;
            String refreshTokenId = token.getIdRefreshToken() != null ? token.getIdRefreshToken().toString() : null;
            if (requiredOwnerId != null && !requiredOwnerId.equals(tokenOwnerId)) {
                log.warn("Intento denegado de revocar refresh token ajeno. Actor ID: {}, Propietario ID: {}",
                        requiredOwnerId, tokenOwnerId != null ? tokenOwnerId : "DESCONOCIDO");
                auditIndependent(
                        requiredOwnerId,
                        null,
                        "LOGOUT_DENEGADO",
                        "sesion",
                        refreshTokenId,
                        Map.of("motivo", "refresh_token_ajeno"),
                        ipAddress
                );
                throw new AccessDeniedException(
                        "No cuenta con privilegios para revocar una sesión perteneciente a otro usuario.");
            }
            if (!token.isRevocado()) {
                token.setRevocado(true);
                refreshTokenRepository.save(token);
                log.info("Refresh token revocado exitosamente para usuario ID: {}",
                        tokenOwnerId != null ? tokenOwnerId : "DESCONOCIDO");
                auditRequired(
                        tokenOwnerId,
                        tokenOwnerUsername,
                        "LOGOUT_EXITOSO",
                        "sesion",
                        refreshTokenId,
                        Map.of("alcance", "sesion_individual"),
                        ipAddress
                );
            }
        });
    }

    private void auditRequired(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String ipAddress) {
        if (auditoriaIdentityService != null) {
            auditoriaIdentityService.registrarEvento(
                    idUsuarioOperacion,
                    nombreUsuarioOperacion,
                    operacion,
                    entidad,
                    idEntidad,
                    detalles,
                    ipAddress
            );
        }
    }

    private void auditIndependent(
            UUID idUsuarioOperacion,
            String nombreUsuarioOperacion,
            String operacion,
            String entidad,
            String idEntidad,
            Object detalles,
            String ipAddress) {
        if (auditoriaIdentityService != null) {
            auditoriaIdentityService.registrarEventoIndependiente(
                    idUsuarioOperacion,
                    nombreUsuarioOperacion,
                    operacion,
                    entidad,
                    idEntidad,
                    detalles,
                    ipAddress
            );
        }
    }

    @Override
    @Transactional
    public void revokeAllUserTokens(UUID usuarioId) {
        if (usuarioId == null) {
            throw new IllegalArgumentException("El usuarioId no puede ser nulo");
        }
        int revocados = refreshTokenRepository.revokeAllActiveTokensByUsuarioId(usuarioId);
        log.info("Revocación masiva de sesiones completada. Usuario ID: {}, tokens revocados: {}", usuarioId, revocados);
    }

    @Override
    public JWTClaimsSet validateAndParseAccessToken(String accessToken) {
        if (accessToken == null || accessToken.trim().isEmpty()) {
            throw new InvalidTokenException("El access token no puede ser nulo ni estar vacío");
        }

        SignedJWT signedJWT;
        try {
            signedJWT = SignedJWT.parse(accessToken.trim());
        } catch (ParseException e) {
            throw new InvalidTokenException("Formato de token JWT mal formado", e);
        }

        JWSHeader header = signedJWT.getHeader();

        // 1. Verificar algoritmo exclusivo RS256
        if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())) {
            throw new InvalidTokenException("Algoritmo criptográfico no permitido: " + header.getAlgorithm());
        }

        // 2. Verificar identificador de clave 'kid'
        String kid = header.getKeyID();
        if (kid == null || kid.trim().isEmpty()) {
            throw new InvalidTokenException("El encabezado del token no contiene un identificador 'kid'");
        }

        // 3. Obtener clave pública correspondiente desde el JWKSet público (soporta rotación con gracia)
        JWKSet publicJwks = rsaKeyProvider.getPublicJwkSet();
        JWK matchingJwk = publicJwks.getKeyByKeyId(kid);
        if (matchingJwk == null) {
            throw new InvalidTokenException("No se encontró clave pública vigente para el identificador 'kid': " + kid);
        }
        if (!(matchingJwk instanceof RSAKey rsaKey)) {
            throw new InvalidTokenException("La clave pública asociada al kid no es una clave RSA válida");
        }

        // 4. Verificar firma criptográfica asimétrica
        try {
            JWSVerifier verifier = new RSASSAVerifier(rsaKey.toRSAPublicKey());
            if (!signedJWT.verify(verifier)) {
                throw new InvalidTokenException("Firma criptográfica del token inválida");
            }
        } catch (JOSEException e) {
            throw new InvalidTokenException("Fallo al verificar la firma criptográfica del token", e);
        }

        // 5. Extraer y validar claims requeridos
        JWTClaimsSet claimsSet;
        try {
            claimsSet = signedJWT.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new InvalidTokenException("Fallo al procesar los claims del token", e);
        }

        // 6. Validar emisor institucional
        if (!Objects.equals(jwtProperties.getIssuer(), claimsSet.getIssuer())) {
            throw new InvalidTokenException("Emisor inválido en el token: " + claimsSet.getIssuer());
        }

        // 7. Validar expiración temporal estricta (H-MEN-02: exp <= now)
        Date expirationTime = claimsSet.getExpirationTime();
        if (expirationTime == null || !expirationTime.toInstant().isAfter(clock.instant())) {
            throw new InvalidTokenException("El access token ha expirado");
        }

        // 8. Validar presencia de claims obligatorios del SDD
        if (claimsSet.getSubject() == null || claimsSet.getSubject().trim().isEmpty()) {
            throw new InvalidTokenException("El claim 'sub' es obligatorio y está ausente");
        }
        if (claimsSet.getJWTID() == null || claimsSet.getJWTID().trim().isEmpty()) {
            throw new InvalidTokenException("El claim 'jti' es obligatorio y está ausente");
        }
        if (claimsSet.getClaim("username") == null) {
            throw new InvalidTokenException("El claim 'username' es obligatorio y está ausente");
        }
        if (claimsSet.getClaim("correo") == null) {
            throw new InvalidTokenException("El claim 'correo' es obligatorio y está ausente");
        }
        if (claimsSet.getClaim("roles") == null) {
            throw new InvalidTokenException("El claim 'roles' es obligatorio y está ausente");
        }
        if (claimsSet.getClaim("authorities") == null) {
            throw new InvalidTokenException("El claim 'authorities' es obligatorio y está ausente");
        }

        return claimsSet;
    }

    /**
     * Construye y firma un Access Token JWT con algoritmo RS256, cabecera JOSE con 'kid'
     * y los claims canónicos obligatorios definidos en el SDD.
     */
    private String createAccessToken(Usuario usuario, Instant now) {
        Instant expiresAt = now.plusSeconds(ACCESS_TOKEN_EXPIRATION_SECONDS);

        List<String> roles = usuario.getRoles() != null
                ? usuario.getRoles().stream()
                .filter(Objects::nonNull)
                .map(Rol::getNombreRol)
                .filter(Objects::nonNull)
                .sorted()
                .toList()
                : Collections.emptyList();

        List<String> authorities = usuario.getRoles() != null
                ? usuario.getRoles().stream()
                .filter(Objects::nonNull)
                .flatMap(r -> r.getPermisos() != null ? r.getPermisos().stream() : Stream.empty())
                .filter(Objects::nonNull)
                .map(Permiso::getCodigoPermiso)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList()
                : Collections.emptyList();

        JWTClaimsSet claimsSet = new JWTClaimsSet.Builder()
                .issuer(jwtProperties.getIssuer())
                .subject(usuario.getIdUsuario().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .jwtID(UUID.randomUUID().toString())
                .claim("roles", roles)
                .claim("authorities", authorities)
                .claim("username", usuario.getUsername())
                .claim("correo", usuario.getCorreo())
                .build();

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType.JWT)
                .keyID(rsaKeyProvider.getActiveKeyId())
                .build();

        SignedJWT signedJWT = new SignedJWT(header, claimsSet);
        try {
            JWSSigner signer = new RSASSASigner(rsaKeyProvider.getActivePrivateKey());
            signedJWT.sign(signer);
            return signedJWT.serialize();
        } catch (JOSEException e) {
            log.error("Fallo criptográfico al firmar el Access Token con clave RSA activa", e);
            throw new IllegalStateException("Error al firmar el token de acceso asimétrico", e);
        }
    }

    /**
     * Genera una cadena aleatoria de bytes en representación hexadecimal en minúsculas.
     */
    private String generateSecureRandomHex(int byteLength) {
        byte[] randomBytes = new byte[byteLength];
        secureRandom.nextBytes(randomBytes);
        return HexFormat.of().formatHex(randomBytes);
    }

    /**
     * Calcula el digest SHA-256 de una cadena en representación hexadecimal en minúsculas (64 caracteres).
     */
    private String hashSha256(String input) {
        if (input == null) {
            throw new IllegalArgumentException("La entrada para hash SHA-256 no puede ser nula");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo de resumen criptográfico SHA-256 no disponible", e);
        }
    }
}
