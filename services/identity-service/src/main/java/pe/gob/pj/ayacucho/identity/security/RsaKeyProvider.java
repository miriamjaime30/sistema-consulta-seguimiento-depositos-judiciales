package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import pe.gob.pj.ayacucho.identity.config.RsaKeyProperties;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Proveedor y administrador centralizado de claves criptográficas asimétricas RSA (DT-07, OBS-05).
 *
 * <p>Responsabilidades principales:
 * <ul>
 *   <li>Carga segura de la clave privada RSA en producción desde variables de entorno seguras
 *       ({@code JWT_RSA_PRIVATE_KEY_PEM}) en formato PKCS#8.</li>
 *   <li>Generación de pares efímeros en memoria de al menos 2048 bits para desarrollo y pruebas.</li>
 *   <li>Prevención estricta de ejecución con claves efímeras en perfil de producción (fail-fast).</li>
 *   <li>Gestión del identificador de clave {@code kid} para el encabezado JOSE de tokens RS256.</li>
 *   <li>Publicación segura de claves públicas mediante {@link JWKSet} (RFC 7517) con exclusión absoluta
 *       de cualquier parámetro privado.</li>
 *   <li>Rotación atómica y concurrente de claves, manteniendo claves retiradas en el conjunto público
 *       durante un período de gracia de 20 minutos (15 min de vigencia de token más 5 min de clock skew).</li>
 * </ul>
 *
 * <p>Reglas de seguridad:
 * <ul>
 *   <li>No utiliza Lombok.</li>
 *   <li>Nunca se registran ni serializan claves privadas ni material PEM en logs.</li>
 * </ul>
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.2</a>
 */
@Component
public class RsaKeyProvider {

    private static final Logger log = LoggerFactory.getLogger(RsaKeyProvider.class);

    private final RsaKeyProperties properties;
    private final Environment environment;
    private final Clock clock;
    private final AtomicReference<KeyState> state = new AtomicReference<>();

    /**
     * Constructor para inyección estándar de dependencias de Spring Boot.
     *
     * @param properties configuración de claves RSA
     * @param environment entorno de ejecución de Spring
     */
    @Autowired
    public RsaKeyProvider(RsaKeyProperties properties, Environment environment) {
        this(properties, environment, Clock.systemUTC());
    }

    /**
     * Constructor con reloj inyectable para pruebas unitarias controladas en el tiempo.
     *
     * @param properties configuración de claves RSA
     * @param environment entorno de ejecución
     * @param clock reloj para gestión temporal de gracia y emisión
     */
    public RsaKeyProvider(RsaKeyProperties properties, Environment environment, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties no puede ser nulo");
        this.environment = Objects.requireNonNull(environment, "environment no puede ser nulo");
        this.clock = Objects.requireNonNull(clock, "clock no puede ser nulo");
        initialize();
    }

    /**
     * Inicialización del proveedor según el perfil activo y la configuración provista.
     */
    private void initialize() {
        boolean isProd = isProdProfile();
        String pem = properties.getPrivateKeyPem();

        if (pem != null && !pem.trim().isEmpty()) {
            RSAKey loadedKey = parsePkcs8Pem(pem, properties.getKeyId());
            this.state.set(new KeyState(loadedKey, Collections.emptyList()));
            log.info("RsaKeyProvider inicializado desde clave PEM PKCS#8 con kid '{}'", loadedKey.getKeyID());
        } else {
            if (isProd) {
                throw new IllegalStateException(
                        "En perfil de producción 'prod' es obligatorio configurar una clave privada RSA válida mediante "
                                + "la variable de entorno JWT_RSA_PRIVATE_KEY_PEM o la propiedad security.jwt.rsa.private-key-pem"
                );
            }
            RSAKey ephemeralKey = generateEphemeralKey(properties.getKeyId());
            this.state.set(new KeyState(ephemeralKey, Collections.emptyList()));
            log.info("RsaKeyProvider inicializado con clave efímera en memoria (perfil no productivo) con kid '{}'",
                    ephemeralKey.getKeyID());
        }
    }

    /**
     * Determina si el entorno actual se encuentra ejecutándose bajo perfil de producción.
     */
    private boolean isProdProfile() {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Decodifica una clave privada RSA en formato PKCS#8 PEM y deriva su clave pública a partir de sus parámetros CRT.
     */
    private RSAKey parsePkcs8Pem(String pem, String keyId) {
        if (pem == null || pem.trim().isEmpty()) {
            throw new IllegalArgumentException("El contenido PEM de la clave privada está vacío o es nulo");
        }
        if (keyId == null || keyId.trim().isEmpty()) {
            throw new IllegalArgumentException("El identificador kid no puede ser nulo ni estar vacío");
        }

        String cleaned = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");

        byte[] derBytes;
        try {
            derBytes = Base64.getDecoder().decode(cleaned);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("El contenido PEM de la clave privada no contiene un Base64 válido", e);
        }

        KeyFactory keyFactory;
        try {
            keyFactory = KeyFactory.getInstance("RSA");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo RSA no soportado en la plataforma JVM", e);
        }

        PrivateKey privateKey;
        try {
            privateKey = keyFactory.generatePrivate(new PKCS8EncodedKeySpec(derBytes));
        } catch (InvalidKeySpecException e) {
            throw new IllegalArgumentException("La clave privada provista no es una clave PKCS#8 RSA válida", e);
        }

        if (!(privateKey instanceof RSAPrivateCrtKey crtKey)) {
            throw new IllegalArgumentException(
                    "La clave privada RSA provista no implementa RSAPrivateCrtKey y no permite derivar la clave pública de forma segura"
            );
        }

        BigInteger modulus = crtKey.getModulus();
        BigInteger publicExponent = crtKey.getPublicExponent();
        if (modulus == null || publicExponent == null || publicExponent.signum() <= 0) {
            throw new IllegalArgumentException(
                    "No es posible derivar el módulo y exponente público desde la clave privada provista"
            );
        }

        int bitLength = modulus.bitLength();
        if (bitLength < 2048) {
            throw new IllegalArgumentException(
                    "El tamaño de la clave RSA (" + bitLength + " bits) es inferior al mínimo de 2048 bits requerido por RNF-SEC-02"
            );
        }

        RSAPublicKey publicKey;
        try {
            publicKey = (RSAPublicKey) keyFactory.generatePublic(new RSAPublicKeySpec(modulus, publicExponent));
        } catch (InvalidKeySpecException e) {
            throw new IllegalArgumentException("Error al reconstruir la clave pública RSA a partir de los parámetros CRT", e);
        }

        return buildRsaKey(publicKey, crtKey, keyId.trim());
    }

    /**
     * Genera un par de claves efímero RSA de 2048 bits en memoria para desarrollo o pruebas.
     */
    private RSAKey generateEphemeralKey(String keyId) {
        String effectiveKid = (keyId == null || keyId.trim().isEmpty()) ? "identity-dev-key" : keyId.trim();
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return buildRsaKey((RSAPublicKey) pair.getPublic(), (RSAPrivateKey) pair.getPrivate(), effectiveKid);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Algoritmo RSA no soportado en la plataforma JVM", e);
        }
    }

    /**
     * Ensambla una estructura {@link RSAKey} completa con metadatos JOSE para RS256.
     */
    private RSAKey buildRsaKey(RSAPublicKey publicKey, RSAPrivateKey privateKey, String keyId) {
        return new RSAKey.Builder(publicKey)
                .privateKey(privateKey)
                .keyID(keyId)
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .issueTime(Date.from(clock.instant()))
                .build();
    }

    /**
     * Valida la consistencia criptográfica entre la clave privada y pública mediante firma y verificación.
     */
    private void validateKeyCoherence(RSAKey rsaKey) {
        try {
            RSAPrivateKey priv = rsaKey.toRSAPrivateKey();
            RSAPublicKey pub = rsaKey.toRSAPublicKey();
            if (priv == null || pub == null) {
                throw new IllegalArgumentException("La clave RSA debe contener tanto componente privado como componente público");
            }
            if (priv instanceof RSAPrivateCrtKey crt) {
                if (!crt.getModulus().equals(pub.getModulus()) || !crt.getPublicExponent().equals(pub.getPublicExponent())) {
                    throw new IllegalArgumentException("Incoherencia matemática entre los parámetros CRT de la clave privada y la clave pública");
                }
            }
            byte[] testPayload = new byte[]{10, 20, 30, 40, 50};
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(priv);
            signer.update(testPayload);
            byte[] signature = signer.sign();

            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(pub);
            verifier.update(testPayload);
            if (!verifier.verify(signature)) {
                throw new IllegalArgumentException("La verificación criptográfica SHA256withRSA entre clave privada y pública falló");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Fallo al validar la coherencia criptográfica de la clave RSA", e);
        }
    }

    /**
     * Rota de forma atómica la clave activa actual hacia la nueva clave RSA suministrada.
     * La clave anterior se traslada a la lista de claves retiradas con su marca temporal.
     *
     * @param newRsaKey nueva clave RSA completa (con clave privada y pública)
     */
    public void rotateKey(RSAKey newRsaKey) {
        if (newRsaKey == null) {
            throw new IllegalArgumentException("La nueva clave RSA no puede ser nula");
        }
        if (!newRsaKey.isPrivate()) {
            throw new IllegalArgumentException("La nueva clave RSA debe contener la clave privada para firma");
        }
        String newKid = newRsaKey.getKeyID();
        if (newKid == null || newKid.trim().isEmpty()) {
            throw new IllegalArgumentException("La nueva clave RSA debe contener un kid no nulo ni vacío");
        }
        RSAPublicKey pubKey;
        try {
            pubKey = newRsaKey.toRSAPublicKey();
        } catch (Exception e) {
            throw new IllegalArgumentException("No se pudo obtener la clave pública RSA", e);
        }
        if (pubKey == null || pubKey.getModulus().bitLength() < 2048) {
            int bits = pubKey != null ? pubKey.getModulus().bitLength() : 0;
            throw new IllegalArgumentException("La nueva clave RSA (" + bits + " bits) debe tener al menos 2048 bits");
        }

        validateKeyCoherence(newRsaKey);

        Instant now = clock.instant();
        state.updateAndGet(current -> {
            if (newKid.equals(current.activeKey.getKeyID())) {
                throw new IllegalArgumentException(
                        "El nuevo kid ('" + newKid + "') coincide con el kid de la clave activa actual"
                );
            }
            for (RetiredKeyEntry retired : current.retiredKeys) {
                if (newKid.equals(retired.getPublicJwk().getKeyID())) {
                    throw new IllegalArgumentException(
                            "El nuevo kid ('" + newKid + "') colisiona con el kid de una clave retirada vigente"
                    );
                }
            }
            long graceMillis = properties.getGracePeriodMinutes() * 60_000L;
            Instant cutoff = now.minusMillis(graceMillis);
            List<RetiredKeyEntry> updatedRetired = new ArrayList<>();
            updatedRetired.add(new RetiredKeyEntry(current.activeKey, now));
            for (RetiredKeyEntry entry : current.retiredKeys) {
                if (!entry.getRetiredAt().isBefore(cutoff)) {
                    updatedRetired.add(entry);
                }
            }
            log.info("Rotación de clave RSA ejecutada. Nuevo kid activo: '{}', clave previa en período de gracia: '{}'",
                    newKid, current.activeKey.getKeyID());
            return new KeyState(newRsaKey, updatedRetired);
        });
    }

    /**
     * Genera un nuevo par de claves efímero con el identificador {@code newKid} y lo rota como clave activa.
     *
     * @param newKid identificador de la nueva clave
     * @return instancia de la nueva {@link RSAKey} generada y rotada
     */
    public RSAKey rotateKey(String newKid) {
        if (newKid == null || newKid.trim().isEmpty()) {
            throw new IllegalArgumentException("El kid para la nueva clave no puede ser nulo ni vacío");
        }
        RSAKey newKey = generateEphemeralKey(newKid.trim());
        rotateKey(newKey);
        return newKey;
    }

    /**
     * Obtiene la clave privada RSA activa para firma de tokens JWT (RS256).
     *
     * @return {@link RSAPrivateKey} activa
     */
    public RSAPrivateKey getActivePrivateKey() {
        try {
            return state.get().activeKey.toRSAPrivateKey();
        } catch (Exception e) {
            throw new IllegalStateException("Error al extraer la clave privada RSA activa", e);
        }
    }

    /**
     * Obtiene la clave pública RSA activa.
     *
     * @return {@link RSAPublicKey} activa
     */
    public RSAPublicKey getActivePublicKey() {
        try {
            return state.get().activeKey.toRSAPublicKey();
        } catch (Exception e) {
            throw new IllegalStateException("Error al extraer la clave pública RSA activa", e);
        }
    }

    /**
     * Obtiene el identificador de clave {@code kid} activo para el encabezado JOSE.
     *
     * @return identificador kid
     */
    public String getActiveKeyId() {
        return state.get().activeKey.getKeyID();
    }

    /**
     * Obtiene la estructura {@link RSAKey} activa completa (con clave privada y pública).
     *
     * @return {@link RSAKey} activa
     */
    public RSAKey getActiveRsaKey() {
        return state.get().activeKey;
    }

    /**
     * Obtiene el conjunto JWK público vigente según el estándar RFC 7517.
     *
     * <p>Garantías de seguridad:
     * <ul>
     *   <li>Contiene la clave pública activa y todas las claves públicas retiradas vigentes dentro
     *       de su período de gracia (20 minutos).</li>
     *   <li>Excluye absolutamente todo parámetro privado (d, p, q, dp, dq, qi). Ningún elemento
     *       permite derivar o recuperar claves privadas.</li>
     * </ul>
     *
     * @return {@link JWKSet} exclusivamente público
     */
    public JWKSet getPublicJwkSet() {
        KeyState current = state.get();
        Instant now = clock.instant();
        long graceMillis = properties.getGracePeriodMinutes() * 60_000L;
        Instant cutoff = now.minusMillis(graceMillis);

        List<JWK> jwks = new ArrayList<>();
        jwks.add(current.activeKey.toPublicJWK());

        for (RetiredKeyEntry entry : current.retiredKeys) {
            if (!entry.getRetiredAt().isBefore(cutoff)) {
                jwks.add(entry.getPublicJwk().toPublicJWK());
            }
        }
        return new JWKSet(jwks);
    }

    /**
     * Depura explícitamente de la memoria las claves retiradas cuyo período de gracia haya expirado.
     */
    public void purgeExpiredRetiredKeys() {
        Instant now = clock.instant();
        long graceMillis = properties.getGracePeriodMinutes() * 60_000L;
        Instant cutoff = now.minusMillis(graceMillis);

        state.updateAndGet(current -> {
            List<RetiredKeyEntry> filtered = new ArrayList<>();
            boolean changed = false;
            for (RetiredKeyEntry entry : current.retiredKeys) {
                if (!entry.getRetiredAt().isBefore(cutoff)) {
                    filtered.add(entry);
                } else {
                    changed = true;
                }
            }
            return changed ? new KeyState(current.activeKey, filtered) : current;
        });
    }

    /**
     * Retorna una vista inmutable de las entradas de claves retiradas actualmente registradas.
     *
     * @return lista de {@link RetiredKeyEntry}
     */
    public List<RetiredKeyEntry> getRetiredKeyEntries() {
        return state.get().retiredKeys;
    }

    /**
     * Estado inmutable de claves para garantizar coherencia en accesos concurrentes.
     */
    private static final class KeyState {
        final RSAKey activeKey;
        final List<RetiredKeyEntry> retiredKeys;

        KeyState(RSAKey activeKey, List<RetiredKeyEntry> retiredKeys) {
            this.activeKey = activeKey;
            this.retiredKeys = Collections.unmodifiableList(new ArrayList<>(retiredKeys));
        }
    }

    /**
     * Entrada de clave retirada conservada durante el período de gracia.
     */
    public static final class RetiredKeyEntry {
        private final RSAKey publicJwk;
        private final Instant retiredAt;

        public RetiredKeyEntry(RSAKey key, Instant retiredAt) {
            Objects.requireNonNull(key, "key no puede ser nula");
            this.publicJwk = key.toPublicJWK();
            this.retiredAt = Objects.requireNonNull(retiredAt, "retiredAt no puede ser nulo");
        }

        public RSAKey getPublicJwk() {
            return publicJwk;
        }

        public Instant getRetiredAt() {
            return retiredAt;
        }
    }
}
