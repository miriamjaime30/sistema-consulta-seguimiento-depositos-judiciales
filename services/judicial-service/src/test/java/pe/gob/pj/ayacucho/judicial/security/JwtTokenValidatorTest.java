package pe.gob.pj.ayacucho.judicial.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import pe.gob.pj.ayacucho.judicial.config.JwtProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.GrantedAuthority;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenValidatorTest {

    private static final String DEFAULT_ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String DEFAULT_KID = "identity-2026-v1";

    private RSAKey activeRsaKey;
    private RSAKey untrustedRsaKey;
    private JwtProperties jwtProperties;
    private Clock fixedClock;
    private Instant fixedNow;
    private JwtTokenValidator validator;

    @BeforeEach
    void setUp() throws Exception {
        activeRsaKey = new RSAKeyGenerator(2048)
            .keyID(DEFAULT_KID)
            .generate();

        untrustedRsaKey = new RSAKeyGenerator(2048)
            .keyID("untrusted-key-99")
            .generate();

        jwtProperties = new JwtProperties();
        jwtProperties.setIssuer(DEFAULT_ISSUER);
        jwtProperties.setJwksUri("http://localhost:8081/.well-known/jwks.json");

        fixedNow = Instant.parse("2026-11-18T12:00:00Z");
        fixedClock = Clock.fixed(fixedNow, ZoneId.of("UTC"));

        JWKSet jwkSet = new JWKSet(Collections.singletonList(activeRsaKey.toPublicJWK()));
        JWKSource<SecurityContext> jwkSource = new ImmutableJWKSet<>(jwkSet);

        validator = new JwtTokenValidator(jwtProperties, fixedClock, jwkSource);
    }

    private String buildToken(String kid, JWSAlgorithm alg, String issuer, String sub,
                              Instant iat, Instant exp, Instant nbf,
                              List<String> roles, List<String> authorities,
                              RSAKey signingKey) throws Exception {
        JWSHeader header = new JWSHeader.Builder(alg)
            .type(JOSEObjectType.JWT)
            .keyID(kid)
            .build();

        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
            .issuer(issuer)
            .subject(sub)
            .issueTime(Date.from(iat))
            .expirationTime(Date.from(exp))
            .jwtID(UUID.randomUUID().toString())
            .claim("username", "carlos.mendoza")
            .claim("correo", "fixture-user-014@example.test");

        if (nbf != null) {
            builder.notBeforeTime(Date.from(nbf));
        }
        if (roles != null) {
            builder.claim("roles", roles);
        }
        if (authorities != null) {
            builder.claim("authorities", authorities);
        }

        SignedJWT signedJWT = new SignedJWT(header, builder.build());
        JWSSigner signer = new RSASSASigner(signingKey.toPrivateKey());
        signedJWT.sign(signer);
        return signedJWT.serialize();
    }

    @Test
    @DisplayName("Debe validar exitosamente un Access Token RS256 con firma válida y claims canónicos")
    void debeValidarTokenValido() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        List<String> roles = List.of("PERSONAL_JUDICIAL");
        List<String> authorities = List.of("DEPOSITO_REGISTRAR", "REPORTE_CONSULTAR");

        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, subUuid,
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), null,
            roles, authorities, activeRsaKey
        );

        JWTClaimsSet claims = validator.parseAndValidateClaims(token);
        assertNotNull(claims);
        assertEquals(subUuid, claims.getSubject());
        assertEquals(DEFAULT_ISSUER, claims.getIssuer());
        assertEquals(roles, claims.getStringListClaim("roles"));
        assertEquals(authorities, claims.getStringListClaim("authorities"));
    }

    @Test
    @DisplayName("Debe rechazar un token con firma inválida (firmado con clave no correspondiente al kid)")
    void debeRechazarFirmaInvalida() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        // Se declara el kid activo en la cabecera pero se firma con untrustedRsaKey
        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, subUuid,
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), null,
            List.of("PERSONAL_JUDICIAL"), List.of(), untrustedRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("Firma criptográfica del token inválida"));
    }

    @Test
    @DisplayName("Debe rechazar un token con emisor institucional (iss) incorrecto")
    void debeRechazarIssuerIncorrecto() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, "https://malicious-issuer.com/auth", subUuid,
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), null,
            List.of("PERSONAL_JUDICIAL"), List.of(), activeRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("Emisor institucional inválido"));
    }

    @Test
    @DisplayName("Debe rechazar un token expirado (exp anterior o igual al reloj actual)")
    void debeRechazarTokenExpirado() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, subUuid,
            fixedNow.minus(30, ChronoUnit.MINUTES), fixedNow.minus(1, ChronoUnit.MINUTES), null,
            List.of("PERSONAL_JUDICIAL"), List.of(), activeRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("El token de acceso ha expirado"));
    }

    @Test
    @DisplayName("Debe rechazar un token con algoritmo no permitido (ej. HS256 simétrico)")
    void debeRechazarAlgoritmoNoPermitido() throws Exception {
        byte[] secret = new byte[32];
        new Random().nextBytes(secret);

        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256)
            .type(JOSEObjectType.JWT)
            .keyID(DEFAULT_KID)
            .build();

        JWTClaimsSet claims = new JWTClaimsSet.Builder()
            .issuer(DEFAULT_ISSUER)
            .subject(UUID.randomUUID().toString())
            .expirationTime(Date.from(fixedNow.plus(15, ChronoUnit.MINUTES)))
            .build();

        SignedJWT signedJWT = new SignedJWT(header, claims);
        signedJWT.sign(new MACSigner(secret));
        String token = signedJWT.serialize();

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("Algoritmo criptográfico no permitido"));
    }

    @Test
    @DisplayName("Debe rechazar un token con identificador 'kid' desconocido ausente en JWKS")
    void debeRechazarKidDesconocido() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        String token = buildToken(
            "unknown-kid-404", JWSAlgorithm.RS256, DEFAULT_ISSUER, subUuid,
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), null,
            List.of("PERSONAL_JUDICIAL"), List.of(), activeRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("No se encontró clave pública vigente en JWKS")
            || ex.getMessage().contains("Clave desconocida"));
    }

    @Test
    @DisplayName("Debe rechazar un token cuyo 'sub' no tiene formato de UUID válido")
    void debeRechazarSubjectNoUuid() throws Exception {
        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, "admin_user_login", // No es UUID
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), null,
            List.of("ADMINISTRADOR"), List.of(), activeRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("no es un identificador UUID válido"));
    }

    @Test
    @DisplayName("Debe rechazar un token con fecha de inicio de vigencia (nbf) futura")
    void debeRechazarTokenConNbfFuturo() throws Exception {
        String subUuid = UUID.randomUUID().toString();
        String token = buildToken(
            DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, subUuid,
            fixedNow, fixedNow.plus(15, ChronoUnit.MINUTES), fixedNow.plus(5, ChronoUnit.MINUTES),
            List.of("PERSONAL_JUDICIAL"), List.of(), activeRsaKey
        );

        BadCredentialsException ex = assertThrows(BadCredentialsException.class,
            () -> validator.parseAndValidateClaims(token));
        assertTrue(ex.getMessage().contains("nbf futuro"));
    }

    @Test
    @DisplayName("Debe rechazar tokens nulos, vacíos o mal formados")
    void debeRechazarTokensNulosOMalFormados() {
        assertThrows(BadCredentialsException.class, () -> validator.parseAndValidateClaims(null));
        assertThrows(BadCredentialsException.class, () -> validator.parseAndValidateClaims(""));
        assertThrows(BadCredentialsException.class, () -> validator.parseAndValidateClaims("texto.no.jwt"));
    }
}
