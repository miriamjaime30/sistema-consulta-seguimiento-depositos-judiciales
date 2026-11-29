package pe.gob.pj.ayacucho.reports.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias de JwtTokenValidator en reports-service")
class JwtTokenValidatorTest {

    private static final String DEFAULT_ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String DEFAULT_KID = "identity-key-2026";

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
                .keyID("untrusted-key")
                .generate();

        jwtProperties = new JwtProperties();
        jwtProperties.setIssuer(DEFAULT_ISSUER);
        jwtProperties.setJwksUri("http://localhost:8081/.well-known/jwks.json");

        fixedNow = Instant.parse("2026-11-24T12:00:00Z");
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
                .claim("username", "operador.judicial")
                .claim("correo", "fixture-user-026@example.test");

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
    @DisplayName("Token RS256 válido con firma correcta es aceptado y parseado")
    void tokenValidoEsAceptado() throws Exception {
        String token = buildToken(
                DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, UUID.randomUUID().toString(),
                fixedNow, fixedNow.plusSeconds(900), fixedNow,
                List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"), activeRsaKey
        );

        JWTClaimsSet claims = validator.parseAndValidateClaims(token);

        assertThat(claims).isNotNull();
        assertThat(claims.getIssuer()).isEqualTo(DEFAULT_ISSUER);
        assertThat(claims.getStringListClaim("roles")).containsExactly("PERSONAL_JUDICIAL");
        assertThat(claims.getStringListClaim("authorities")).containsExactly("REPORTE_CONSULTAR");
    }

    @Test
    @DisplayName("Token expirado es rechazado con BadCredentialsException")
    void tokenExpiradoEsRechazado() throws Exception {
        String token = buildToken(
                DEFAULT_KID, JWSAlgorithm.RS256, DEFAULT_ISSUER, UUID.randomUUID().toString(),
                fixedNow.minusSeconds(1800), fixedNow.minusSeconds(900), null,
                List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"), activeRsaKey
        );

        assertThatThrownBy(() -> validator.parseAndValidateClaims(token))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("ha expirado");
    }

    @Test
    @DisplayName("Token con emisor incorrecto es rechazado")
    void tokenEmisorIncorrectoEsRechazado() throws Exception {
        String token = buildToken(
                DEFAULT_KID, JWSAlgorithm.RS256, "https://malicious-issuer.com", UUID.randomUUID().toString(),
                fixedNow, fixedNow.plusSeconds(900), null,
                List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"), activeRsaKey
        );

        assertThatThrownBy(() -> validator.parseAndValidateClaims(token))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Emisor inválido");
    }

    @Test
    @DisplayName("Token firmado con clave no confiable es rechazado")
    void tokenClaveNoConfiableEsRechazado() throws Exception {
        String token = buildToken(
                "untrusted-key", JWSAlgorithm.RS256, DEFAULT_ISSUER, UUID.randomUUID().toString(),
                fixedNow, fixedNow.plusSeconds(900), null,
                List.of("PERSONAL_JUDICIAL"), List.of("REPORTE_CONSULTAR"), untrustedRsaKey
        );

        assertThatThrownBy(() -> validator.parseAndValidateClaims(token))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Clave pública no encontrada");
    }
}
