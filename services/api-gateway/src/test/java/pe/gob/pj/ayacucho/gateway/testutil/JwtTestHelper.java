package pe.gob.pj.ayacucho.gateway.testutil;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Utilidad para generación de claves RSA, conjuntos JWKS y tokens JWT RS256 de prueba.
 */
public class JwtTestHelper {

    public static final String DEFAULT_ISSUER = "https://pj.ayacucho.gob.pe/identity";
    public static final String KEY_ID = "gateway-test-key-01";

    private final RSAKey rsaJWK;
    private final JWSSigner signer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JwtTestHelper() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();

            this.rsaJWK = new RSAKey.Builder((RSAPublicKey) kp.getPublic())
                    .privateKey((RSAPrivateKey) kp.getPrivate())
                    .keyID(KEY_ID)
                    .build();

            this.signer = new RSASSASigner(rsaJWK);
        } catch (Exception e) {
            throw new RuntimeException("Error al inicializar JwtTestHelper", e);
        }
    }

    public String getJwkSetJson() {
        JWKSet jwkSet = new JWKSet(rsaJWK.toPublicJWK());
        try {
            return objectMapper.writeValueAsString(jwkSet.toJSONObject());
        } catch (Exception e) {
            throw new RuntimeException("Error al serializar JWKS a JSON", e);
        }
    }

    public String generateValidToken(String subject, String role) {
        return generateValidToken(subject, List.of(role), List.of());
    }

    public String generateValidToken(String subject, List<String> roles, List<String> permissions) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(DEFAULT_ISSUER)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .jwtID(UUID.randomUUID().toString())
                .claim("email", subject + "@pj.ayacucho.gob.pe");

        if (roles != null && !roles.isEmpty()) {
            builder.claim("roles", roles);
        }
        if (permissions != null && !permissions.isEmpty()) {
            builder.claim("permissions", permissions);
        }

        return sign(builder.build(), this.signer, KEY_ID);
    }

    public String generateExpiredToken(String subject) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer(DEFAULT_ISSUER)
                .issueTime(Date.from(now.minusSeconds(7200)))
                .expirationTime(Date.from(now.minusSeconds(3600))) // Expirado hace 1 hora
                .jwtID(UUID.randomUUID().toString())
                .build();

        return sign(claims, this.signer, KEY_ID);
    }

    public String generateWrongIssuerToken(String subject) {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(subject)
                .issuer("https://entidad-no-autorizada.com/fake")
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .jwtID(UUID.randomUUID().toString())
                .build();

        return sign(claims, this.signer, KEY_ID);
    }

    public String generateInvalidSignatureToken(String subject) {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair differentKp = kpg.generateKeyPair();
            JWSSigner foreignSigner = new RSASSASigner(differentKp.getPrivate());

            Instant now = Instant.now();
            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .subject(subject)
                    .issuer(DEFAULT_ISSUER)
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plusSeconds(3600)))
                    .jwtID(UUID.randomUUID().toString())
                    .build();

            return sign(claims, foreignSigner, "untrusted-key-id");
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Error al generar clave foránea", e);
        }
    }

    private String sign(JWTClaimsSet claims, JWSSigner jwsSigner, String kid) {
        try {
            SignedJWT signedJWT = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(),
                    claims
            );
            signedJWT.sign(jwsSigner);
            return signedJWT.serialize();
        } catch (Exception e) {
            throw new RuntimeException("Error al firmar token JWT", e);
        }
    }
}
