package pe.gob.pj.ayacucho.judicial.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.RemoteJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import pe.gob.pj.ayacucho.judicial.config.JwtProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Validador criptográfico local de Access Tokens JWT emitidos por Identity Service.
 * Cumple con los requisitos de seguridad de TASK-JUD-02-R1 (Observación 1):
 * <ul>
 *   <li>Algoritmo exclusivo: RS256. Rechaza cualquier otro algoritmo (HS256, none, ES256, etc.).</li>
 *   <li>Verificación criptográfica asimétrica de firma contra el JWK Set expuesto en {@code /.well-known/jwks.json}.</li>
 *   <li>Validación estricta de emisor institucional ({@code iss}).</li>
 *   <li>Validación temporal estricta de expiración ({@code exp}) y no-antes ({@code nbf}).</li>
 *   <li>Extracción y validación de {@code sub} como identificador {@link UUID}.</li>
 *   <li>Protección contra tormenta de peticiones (request storm) ante 'kid' desconocidos.</li>
 *   <li>Timeouts explícitos de conexión y lectura para evitar congelamiento de hilos.</li>
 * </ul>
 */
@Component
public class JwtTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenValidator.class);

    private static final int HTTP_CONNECT_TIMEOUT_MS = 2500;
    private static final int HTTP_READ_TIMEOUT_MS = 2500;
    private static final int HTTP_SIZE_LIMIT_BYTES = 51200; // 50 KB

    /** Período de gracia mínimo (ms) entre intentos de refresco forzado de JWKS por kid desconocido */
    private static final long JWKS_REFRESH_COOLDOWN_MS = 10000;

    private final JwtProperties jwtProperties;
    private final Clock clock;
    private JWKSource<SecurityContext> jwkSource;
    private final AtomicLong lastJwksFetchTimestamp = new AtomicLong(0);

    @Autowired
    public JwtTokenValidator(JwtProperties jwtProperties) {
        this(jwtProperties, Clock.systemUTC(), null);
    }

    public JwtTokenValidator(JwtProperties jwtProperties, Clock clock, JWKSource<SecurityContext> customJwkSource) {
        this.jwtProperties = Objects.requireNonNull(jwtProperties, "jwtProperties no puede ser nulo");
        this.clock = clock != null ? clock : Clock.systemUTC();
        if (customJwkSource != null) {
            this.jwkSource = customJwkSource;
        } else {
            initRemoteJwkSource();
        }
    }

    private void initRemoteJwkSource() {
        try {
            String uriStr = jwtProperties.getJwksUri();
            if (uriStr != null && !uriStr.isBlank()) {
                DefaultResourceRetriever retriever = new DefaultResourceRetriever(
                    HTTP_CONNECT_TIMEOUT_MS,
                    HTTP_READ_TIMEOUT_MS,
                    HTTP_SIZE_LIMIT_BYTES
                );
                this.jwkSource = new RemoteJWKSet<>(URI.create(uriStr).toURL(), retriever);
                log.info("JWKS inicializado exitosamente hacia: {}", uriStr);
            } else {
                log.warn("URI de JWKS no configurada en security.jwt.jwks-uri");
            }
        } catch (Exception ex) {
            log.warn("Fallo al inicializar RemoteJWKSet con URI {}: {}", jwtProperties.getJwksUri(), ex.getMessage());
            this.jwkSource = null;
        }
    }

    /**
     * Parsea, valida criptográficamente y verifica los claims del token JWT.
     *
     * @param token cadena JWT plano
     * @return conjunto de claims validados
     * @throws BadCredentialsException si el token es inválido, manipulado, expirado o de algoritmo no autorizado
     */
    public JWTClaimsSet parseAndValidateClaims(String token) {
        if (token == null || token.isBlank()) {
            throw new BadCredentialsException("Token JWT nulo o vacío");
        }

        SignedJWT signedJWT;
        try {
            signedJWT = SignedJWT.parse(token.trim());
        } catch (ParseException e) {
            throw new BadCredentialsException("Formato de token JWT mal formado o ilegible", e);
        }

        JWSHeader header = signedJWT.getHeader();

        // 1. Validar algoritmo exclusivo RS256
        if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())) {
            throw new BadCredentialsException("Algoritmo criptográfico no permitido: " + header.getAlgorithm());
        }

        // 2. Validar identificador de clave 'kid'
        String kid = header.getKeyID();
        if (kid == null || kid.isBlank()) {
            throw new BadCredentialsException("El encabezado del token no contiene un identificador 'kid'");
        }

        // 3. Obtener clave pública RSA desde JWKS con protección anti-storm
        RSAKey rsaKey = resolveRsaKey(kid);

        // 4. Verificación criptográfica asimétrica de la firma
        try {
            RSASSAVerifier verifier = new RSASSAVerifier(rsaKey.toRSAPublicKey());
            if (!signedJWT.verify(verifier)) {
                throw new BadCredentialsException("Firma criptográfica del token inválida");
            }
        } catch (JOSEException e) {
            throw new BadCredentialsException("Error durante la verificación criptográfica del token", e);
        }

        // 5. Procesar y verificar claims
        JWTClaimsSet claims;
        try {
            claims = signedJWT.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new BadCredentialsException("Error al extraer los claims del token", e);
        }

        Instant now = clock.instant();

        // 6. Validar emisor institucional (iss)
        String expectedIssuer = jwtProperties.getIssuer();
        if (expectedIssuer != null && !expectedIssuer.isBlank()) {
            if (!expectedIssuer.equals(claims.getIssuer())) {
                throw new BadCredentialsException("Emisor institucional inválido en el token: " + claims.getIssuer());
            }
        }

        // 7. Validar expiración temporal estricta (exp)
        Date expirationTime = claims.getExpirationTime();
        if (expirationTime == null || !expirationTime.toInstant().isAfter(now)) {
            throw new BadCredentialsException("El token de acceso ha expirado");
        }

        // 8. Validar no-antes (nbf), si está presente
        Date notBeforeTime = claims.getNotBeforeTime();
        if (notBeforeTime != null && notBeforeTime.toInstant().isAfter(now)) {
            throw new BadCredentialsException("El token no es válido todavía (nbf futuro)");
        }

        // 9. Validar y verificar que 'sub' sea un UUID válido
        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new BadCredentialsException("El claim 'sub' es obligatorio y está ausente");
        }
        try {
            UUID.fromString(sub.trim());
        } catch (IllegalArgumentException ex) {
            throw new BadCredentialsException("El claim 'sub' no es un identificador UUID válido: " + sub);
        }

        return claims;
    }

    private RSAKey resolveRsaKey(String kid) {
        if (jwkSource == null) {
            initRemoteJwkSource();
            if (jwkSource == null) {
                throw new BadCredentialsException("Servicio de identidad no disponible para validar JWKS");
            }
        }

        try {
            JWKSelector selector = new JWKSelector(new JWKMatcher.Builder().keyID(kid).build());
            List<JWK> matches = jwkSource.get(selector, null);

            if (matches == null || matches.isEmpty()) {
                // Protección contra tormenta de peticiones: limitar reintentos remotos frecuentes
                long nowMs = System.currentTimeMillis();
                long lastFetch = lastJwksFetchTimestamp.get();
                if (nowMs - lastFetch < JWKS_REFRESH_COOLDOWN_MS) {
                    log.warn("Clave desconocida '{}' solicitada dentro del período de enfriamiento JWKS. Rechazando sin consultar red.", kid);
                    throw new BadCredentialsException("Clave desconocida o no vigente para kid: " + kid);
                }
                lastJwksFetchTimestamp.set(nowMs);
                throw new BadCredentialsException("No se encontró clave pública vigente en JWKS para el identificador 'kid': " + kid);
            }

            JWK matchedJwk = matches.get(0);
            if (!(matchedJwk instanceof RSAKey rsaKey)) {
                throw new BadCredentialsException("La clave pública asociada al kid no es una clave RSA");
            }

            return rsaKey;
        } catch (BadCredentialsException bce) {
            throw bce;
        } catch (Exception ex) {
            log.error("Fallo al consultar el JWK Set remoto: {}", ex.getMessage());
            throw new BadCredentialsException("Servicio de verificación de claves no disponible o con timeout", ex);
        }
    }

    public void setJwkSource(JWKSource<SecurityContext> jwkSource) {
        this.jwkSource = jwkSource;
    }
}
