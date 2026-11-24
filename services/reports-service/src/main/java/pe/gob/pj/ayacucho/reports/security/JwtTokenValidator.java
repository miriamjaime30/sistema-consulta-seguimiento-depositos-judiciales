package pe.gob.pj.ayacucho.reports.security;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.text.ParseException;
import java.time.Clock;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Validador criptográfico local de Access Tokens JWT emitidos por identity-service.
 * - Algoritmo exclusivo: RS256.
 * - Verificación asimétrica contra JWKS público.
 * - Validación de issuer, expiration y no-antes.
 */
@Component
public class JwtTokenValidator {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenValidator.class);

    private static final int HTTP_CONNECT_TIMEOUT_MS = 2500;
    private static final int HTTP_READ_TIMEOUT_MS = 2500;
    private static final int HTTP_SIZE_LIMIT_BYTES = 51200; // 50 KB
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
                log.info("JWKS inicializado exitosamente en reports-service hacia: {}", uriStr);
            } else {
                log.warn("URI de JWKS no configurada en security.jwt.jwks-uri");
            }
        } catch (Exception ex) {
            log.warn("Fallo al inicializar RemoteJWKSet con URI {}: {}", jwtProperties.getJwksUri(), ex.getMessage());
            this.jwkSource = null;
        }
    }

    public JWTClaimsSet parseAndValidateClaims(String token) {
        if (token == null || token.isBlank()) {
            throw new BadCredentialsException("El token JWT es nulo o vacío");
        }

        SignedJWT signedJwt;
        try {
            signedJwt = SignedJWT.parse(token);
        } catch (ParseException e) {
            throw new BadCredentialsException("Formato no válido de token JWT", e);
        }

        JWSHeader header = signedJwt.getHeader();
        if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())) {
            throw new BadCredentialsException("Algoritmo de token no permitido: " + header.getAlgorithm());
        }

        String kid = header.getKeyID();
        if (kid == null || kid.isBlank()) {
            throw new BadCredentialsException("El token no contiene el claim 'kid'");
        }

        RSAKey rsaKey = resolveRsaKey(kid);
        if (rsaKey == null) {
            throw new BadCredentialsException("Clave pública no encontrada para kid: " + kid);
        }

        try {
            RSASSAVerifier verifier = new RSASSAVerifier(rsaKey);
            if (!signedJwt.verify(verifier)) {
                throw new BadCredentialsException("Firma criptográfica inválida en token JWT");
            }
        } catch (JOSEException e) {
            throw new BadCredentialsException("Fallo en verificación criptográfica del token", e);
        }

        JWTClaimsSet claims;
        try {
            claims = signedJwt.getJWTClaimsSet();
        } catch (ParseException e) {
            throw new BadCredentialsException("Fallo al parsear claims del token", e);
        }

        Date now = Date.from(clock.instant());

        Date exp = claims.getExpirationTime();
        if (exp == null || exp.before(now)) {
            throw new BadCredentialsException("El token JWT ha expirado");
        }

        Date nbf = claims.getNotBeforeTime();
        if (nbf != null && nbf.after(now)) {
            throw new BadCredentialsException("El token JWT aún no es válido (nbf)");
        }

        String expectedIssuer = jwtProperties.getIssuer();
        if (expectedIssuer != null && !expectedIssuer.equals(claims.getIssuer())) {
            throw new BadCredentialsException("Emisor inválido en token: " + claims.getIssuer());
        }

        return claims;
    }

    private RSAKey resolveRsaKey(String kid) {
        if (jwkSource == null) {
            initRemoteJwkSource();
            if (jwkSource == null) {
                return null;
            }
        }

        JWKSelector selector = new JWKSelector(new JWKMatcher.Builder().keyID(kid).build());
        try {
            List<JWK> matches = jwkSource.get(selector, null);
            if (!matches.isEmpty() && matches.get(0) instanceof RSAKey rsaKey) {
                return rsaKey;
            }
        } catch (Exception ex) {
            log.debug("Excepción consultando JWKSource para kid {}: {}", kid, ex.getMessage());
        }

        long lastFetch = lastJwksFetchTimestamp.get();
        long currentMs = System.currentTimeMillis();
        if (currentMs - lastFetch > JWKS_REFRESH_COOLDOWN_MS) {
            if (lastJwksFetchTimestamp.compareAndSet(lastFetch, currentMs)) {
                log.info("Refrescando JWKS para resolver kid {}", kid);
                initRemoteJwkSource();
                try {
                    List<JWK> matches = jwkSource != null ? jwkSource.get(selector, null) : List.of();
                    if (!matches.isEmpty() && matches.get(0) instanceof RSAKey rsaKey) {
                        return rsaKey;
                    }
                } catch (Exception ex) {
                    log.warn("Fallo en reintento de JWKS para kid {}: {}", kid, ex.getMessage());
                }
            }
        }

        return null;
    }
}
