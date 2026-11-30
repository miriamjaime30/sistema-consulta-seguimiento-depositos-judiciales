package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import pe.gob.pj.ayacucho.identity.config.RsaKeyProperties;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas unitarias exhaustivas para {@link RsaKeyProvider}.
 *
 * <p>Cubre los requisitos de TASK-ID-07 (DT-07, OBS-05, RNF-SEC-02, RNF-SEC-07):
 * <ul>
 *   <li>Inicialización por ambiente (dev, test, prod).</li>
 *   <li>Carga segura de PKCS#8 PEM y validación de parámetros CRT.</li>
 *   <li>Rechazo estricto de claves débiles (&lt; 2048 bits), no RSA o corruptas.</li>
 *   <li>Gestión del identificador {@code kid} en claves y JWKSet.</li>
 *   <li>Mecanismo de rotación atómica y retención en período de gracia (20 min).</li>
 *   <li>Exclusión absoluta de material privado en salidas públicas y serializaciones JSON.</li>
 *   <li>Acceso y rotación bajo concurrencia multi-hilo.</li>
 * </ul>
 */
@DisplayName("RsaKeyProvider — Pruebas unitarias TASK-ID-07 (DT-07, OBS-05)")
class RsaKeyProviderTest {

    // -------------------------------------------------------------------------
    // Helper: Reloj mutable para control exacto del tiempo sin Thread.sleep()
    // -------------------------------------------------------------------------
    static class MutableClock extends Clock {
        private Instant instant;
        private final ZoneId zone;

        MutableClock(Instant initial, ZoneId zone) {
            this.instant = initial;
            this.zone = zone;
        }

        void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    // -------------------------------------------------------------------------
    // Helpers de generación de claves en memoria para pruebas
    // -------------------------------------------------------------------------
    private String pemMarker(String boundary) {
        return "-----" + boundary + " " + "PRIVATE" + " KEY" + "-----";
    }

    private String generatePkcs8Pem(int keyBits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(keyBits);
        KeyPair pair = generator.generateKeyPair();
        byte[] der = pair.getPrivate().getEncoded();
        String b64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der);
        return pemMarker("BEGIN") + "\n" + b64 + "\n" + pemMarker("END") + "\n";
    }

    private String generateEcPkcs8Pem() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        KeyPair pair = generator.generateKeyPair();
        byte[] der = pair.getPrivate().getEncoded();
        String b64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(der);
        return pemMarker("BEGIN") + "\n" + b64 + "\n" + pemMarker("END") + "\n";
    }

    private RSAKey generateRsaKey(String kid, int keyBits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(keyBits);
        KeyPair pair = generator.generateKeyPair();
        return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey((RSAPrivateKey) pair.getPrivate())
                .keyID(kid)
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .build();
    }

    // =========================================================================
    // 1. INICIALIZACIÓN POR PERFILES Y CARGA DE CLAVES
    // =========================================================================
    @Nested
    @DisplayName("1. Inicialización y carga de claves por perfil")
    class InitializationTests {

        @Test
        @DisplayName("Genera clave efímera RSA de al menos 2048 bits en perfil dev cuando no hay PEM")
        void initializesEphemeralKeyInDevProfile() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("identity-dev-test");
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("dev");

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            assertThat(provider.getActiveKeyId()).isEqualTo("identity-dev-test");
            assertThat(provider.getActivePublicKey().getModulus().bitLength()).isGreaterThanOrEqualTo(2048);
            assertThat(provider.getActivePrivateKey()).isNotNull();
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(1);
        }

        @Test
        @DisplayName("Genera clave efímera RSA en perfil test cuando no hay PEM")
        void initializesEphemeralKeyInTestProfile() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("identity-test-key");
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("test");

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            assertThat(provider.getActiveKeyId()).isEqualTo("identity-test-key");
            assertThat(provider.getActivePublicKey().getModulus().bitLength()).isGreaterThanOrEqualTo(2048);
            assertThat(provider.getActivePrivateKey()).isNotNull();
        }

        @Test
        @DisplayName("Falla el arranque en perfil prod si falta la variable JWT_RSA_PRIVATE_KEY_PEM (Fail-Fast)")
        void failsInProdProfileWhenPemIsMissing() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setPrivateKeyPem("");
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("prod");

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("En perfil de producción 'prod' es obligatorio configurar una clave privada RSA válida");
        }

        @Test
        @DisplayName("Falla el arranque en perfil production si el PEM contiene solo espacios en blanco")
        void failsInProductionProfileWhenPemIsBlank() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setPrivateKeyPem("   \n\t  ");
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("production");

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT_RSA_PRIVATE_KEY_PEM");
        }

        @Test
        @DisplayName("Carga exitosamente una clave privada PKCS#8 PEM válida en perfil prod")
        void loadsValidPkcs8PemInProdProfile() throws Exception {
            String pem = generatePkcs8Pem(2048);
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("identity-prod-2026");
            props.setPrivateKeyPem(pem);
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("prod");

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            assertThat(provider.getActiveKeyId()).isEqualTo("identity-prod-2026");
            assertThat(provider.getActivePublicKey().getModulus().bitLength()).isEqualTo(2048);
            assertThat(provider.getActivePrivateKey()).isNotNull();
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(1);
        }

        @Test
        @DisplayName("Rechaza un PEM con Base64 corrupto o truncado")
        void rejectsCorruptPem() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setPrivateKeyPem(pemMarker("BEGIN") + "\nEstoNoEsBase64Valido!@#$%^&*\n" + pemMarker("END"));
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("dev");

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("Rechaza una clave privada RSA inferior a 2048 bits (RNF-SEC-02)")
        void rejectsRsaKeyUnder2048Bits() throws Exception {
            String pem1024 = generatePkcs8Pem(1024);
            RsaKeyProperties props = new RsaKeyProperties();
            props.setPrivateKeyPem(pem1024);
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("dev");

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("inferior al mínimo de 2048 bits");
        }

        @Test
        @DisplayName("Rechaza una clave privada que no sea RSA (ej. Curva Elíptica EC)")
        void rejectsNonRsaKey() throws Exception {
            String ecPem = generateEcPkcs8Pem();
            RsaKeyProperties props = new RsaKeyProperties();
            props.setPrivateKeyPem(ecPem);
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles("dev");

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // =========================================================================
    // 2. IDENTIFICACIÓN Y CONFIGURACIÓN KID
    // =========================================================================
    @Nested
    @DisplayName("2. Identificación kid y metadatos JOSE")
    class KeyIdTests {

        @Test
        @DisplayName("El kid activo coincide exactamente con el valor configurado en properties")
        void kidMatchesConfiguredProperty() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("identity-ayacucho-v1");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            assertThat(provider.getActiveKeyId()).isEqualTo("identity-ayacucho-v1");
            assertThat(provider.getActiveRsaKey().getKeyID()).isEqualTo("identity-ayacucho-v1");
        }

        @Test
        @DisplayName("El kid en la clave pública del JWKSet es idéntico al de la clave activa")
        void kidInJwkSetMatchesActiveKey() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("identity-ayacucho-2026");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            JWK activeJwk = provider.getPublicJwkSet().getKeys().get(0);
            assertThat(activeJwk.getKeyID()).isEqualTo("identity-ayacucho-2026");
            assertThat(activeJwk.getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
            assertThat(activeJwk.getKeyUse()).isEqualTo(KeyUse.SIGNATURE);
        }

        @Test
        @DisplayName("Rechaza kid nulo o vacío durante la inicialización desde PEM")
        void rejectsNullOrEmptyKid() throws Exception {
            String pem = generatePkcs8Pem(2048);
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("   ");
            props.setPrivateKeyPem(pem);
            MockEnvironment env = new MockEnvironment();

            assertThatThrownBy(() -> new RsaKeyProvider(props, env))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("kid no puede ser nulo ni estar vacío");
        }
    }

    // =========================================================================
    // 3. ROTACIÓN ATÓMICA Y PERÍODO DE GRACIA (20 MINUTOS)
    // =========================================================================
    @Nested
    @DisplayName("3. Rotación y período de gracia (20 minutos)")
    class RotationAndGracePeriodTests {

        @Test
        @DisplayName("Al rotar, la nueva clave se convierte en activa y la anterior pasa a retiro en JWKS")
        void rotatesKeyAndPreservesPreviousInJwks() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-v1");
            props.setGracePeriodMinutes(20);
            MockEnvironment env = new MockEnvironment();
            MutableClock clock = new MutableClock(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);

            RsaKeyProvider provider = new RsaKeyProvider(props, env, clock);
            assertThat(provider.getActiveKeyId()).isEqualTo("key-v1");

            // Rota a key-v2
            RSAKey keyV2 = generateRsaKey("key-v2", 2048);
            provider.rotateKey(keyV2);

            // Verificaciones post-rotación
            assertThat(provider.getActiveKeyId()).isEqualTo("key-v2");
            assertThat(provider.getActivePublicKey()).isEqualTo(keyV2.toRSAPublicKey());

            JWKSet publicJwks = provider.getPublicJwkSet();
            assertThat(publicJwks.getKeys()).hasSize(2);
            List<String> kids = publicJwks.getKeys().stream().map(JWK::getKeyID).toList();
            assertThat(kids).containsExactly("key-v2", "key-v1");
        }

        @Test
        @DisplayName("La clave anterior se conserva a los 19 min, a los 20 min exactos y expira a los 20 min y 1 ms")
        void previousKeyExpiresAfter20MinutesGracePeriod() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-v1");
            props.setGracePeriodMinutes(20);
            MockEnvironment env = new MockEnvironment();
            MutableClock clock = new MutableClock(Instant.parse("2026-03-01T10:00:00.000Z"), ZoneOffset.UTC);

            RsaKeyProvider provider = new RsaKeyProvider(props, env, clock);

            // 1. Inmediatamente después de la rotación: activa (key-v2) y retirada (key-v1) publicadas
            provider.rotateKey("key-v2");
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(2);
            assertThat(provider.getPublicJwkSet().getKeys().stream().map(JWK::getKeyID).toList())
                    .containsExactly("key-v2", "key-v1");

            // 2. A los 19 minutos (T = 10:19:00.000Z): ambas siguen publicadas
            clock.advance(Duration.ofMinutes(19));
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(2);
            assertThat(provider.getPublicJwkSet().getKeys().stream().map(JWK::getKeyID).toList())
                    .containsExactly("key-v2", "key-v1");

            // 3. A los 20 minutos exactos (T = 10:20:00.000Z): ambas siguen publicadas (límite inclusivo)
            clock.advance(Duration.ofMinutes(1));
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(2);
            assertThat(provider.getPublicJwkSet().getKeys().stream().map(JWK::getKeyID).toList())
                    .containsExactly("key-v2", "key-v1");

            // 4. A los 20 minutos y 1 ms (T = 10:20:00.001Z): la retirada deja de publicarse
            clock.advance(Duration.ofMillis(1));
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(1);
            assertThat(provider.getPublicJwkSet().getKeys().get(0).getKeyID()).isEqualTo("key-v2");

            // 5. Después de ejecutar purgeExpiredRetiredKeys(), la lista de retiradas vencidas queda vacía
            provider.purgeExpiredRetiredKeys();
            assertThat(provider.getRetiredKeyEntries()).isEmpty();

            // 6. La clave activa continúa publicada
            assertThat(provider.getActiveKeyId()).isEqualTo("key-v2");
            assertThat(provider.getPublicJwkSet().getKeys().get(0).getKeyID()).isEqualTo("key-v2");

            // 7. Ninguna JWK publicada contiene material privado
            for (JWK jwk : provider.getPublicJwkSet().getKeys()) {
                assertThat(jwk.isPrivate()).isFalse();
            }
        }

        @Test
        @DisplayName("Rotaciones sucesivas conservan todas las claves vigentes dentro de su período de gracia")
        void multipleRotationsPreserveAllKeysWithinGracePeriod() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-1");
            props.setGracePeriodMinutes(20);
            MockEnvironment env = new MockEnvironment();
            MutableClock clock = new MutableClock(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC);

            RsaKeyProvider provider = new RsaKeyProvider(props, env, clock);

            // Rotación 1 a los 5 minutos (12:05) -> key-2 activa, key-1 retirada
            clock.advance(Duration.ofMinutes(5));
            provider.rotateKey("key-2");

            // Rotación 2 a los 10 minutos (12:10) -> key-3 activa, key-2 y key-1 retiradas
            clock.advance(Duration.ofMinutes(5));
            provider.rotateKey("key-3");

            // A las 12:10, key-1 (retirada a las 12:05) y key-2 (retirada a las 12:10) siguen vigentes
            JWKSet jwksAt1210 = provider.getPublicJwkSet();
            assertThat(jwksAt1210.getKeys()).hasSize(3);
            assertThat(jwksAt1210.getKeys().stream().map(JWK::getKeyID).toList())
                    .containsExactly("key-3", "key-2", "key-1");

            // A las 12:26 (21 minutos después del retiro de key-1 a las 12:05):
            // key-1 debe haber expirado, pero key-2 (retirada a las 12:10, tiene 16 min) sigue vigente
            clock.advance(Duration.ofMinutes(16));
            JWKSet jwksAt1226 = provider.getPublicJwkSet();
            assertThat(jwksAt1226.getKeys()).hasSize(2);
            assertThat(jwksAt1226.getKeys().stream().map(JWK::getKeyID).toList())
                    .containsExactly("key-3", "key-2");
        }

        @Test
        @DisplayName("Rechaza rotación con kid idéntico a la clave activa actual")
        void rejectsRotationWithSameKidAsActive() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-current");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            RSAKey duplicateKey = generateRsaKey("key-current", 2048);

            assertThatThrownBy(() -> provider.rotateKey(duplicateKey))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("coincide con el kid de la clave activa");
        }

        @Test
        @DisplayName("Rechaza rotación si la clave no tiene componente privado")
        void rejectsRotationWithoutPrivateKey() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-active");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            RSAKey fullKey = generateRsaKey("key-public-only", 2048);
            RSAKey publicOnly = fullKey.toPublicJWK();

            assertThatThrownBy(() -> provider.rotateKey(publicOnly))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("debe contener la clave privada para firma");
        }

        @Test
        @DisplayName("Rechaza rotación con clave RSA inferior a 2048 bits")
        void rejectsRotationWithWeakKey() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-active");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            RSAKey weakKey = generateRsaKey("key-weak", 1024);

            assertThatThrownBy(() -> provider.rotateKey(weakKey))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("al menos 2048 bits");
        }
    }

    // =========================================================================
    // 4. SEGURIDAD Y PROTECCIÓN DE CLAVES PRIVADAS
    // =========================================================================
    @Nested
    @DisplayName("4. Seguridad, no exposición de claves privadas y coherencia")
    class SecurityTests {

        @Test
        @DisplayName("El conjunto JWKSet público nunca contiene componentes privados (d, p, q, etc.)")
        void publicJwkSetContainsNoPrivateParameters() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-sec-1");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            provider.rotateKey("key-sec-2");

            JWKSet publicJwks = provider.getPublicJwkSet();
            assertThat(publicJwks.getKeys()).hasSize(2);

            for (JWK jwk : publicJwks.getKeys()) {
                assertThat(jwk.isPrivate())
                        .as("Ningún JWK devuelto debe indicar que es privado")
                        .isFalse();
                RSAKey rsaJwk = (RSAKey) jwk;
                assertThat(rsaJwk.getPrivateExponent()).isNull();
                assertThat(rsaJwk.getFirstPrimeFactor()).isNull();
                assertThat(rsaJwk.getSecondPrimeFactor()).isNull();
                assertThat(rsaJwk.getFirstFactorCRTExponent()).isNull();
                assertThat(rsaJwk.getSecondFactorCRTExponent()).isNull();
                assertThat(rsaJwk.getFirstCRTCoefficient()).isNull();
            }
        }

        @Test
        @DisplayName("La serialización JSON del JWKSet no revela parámetros privados")
        void jsonSerializationContainsNoPrivateParameters() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-sec-json");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            String json = provider.getPublicJwkSet().toString();

            // Debe contener parámetros públicos
            assertThat(json).contains("\"kty\":\"RSA\"");
            assertThat(json).contains("\"use\":\"sig\"");
            assertThat(json).contains("\"alg\":\"RS256\"");
            assertThat(json).contains("\"n\":");
            assertThat(json).contains("\"e\":");

            // Prohibición absoluta de parámetros privados en el JSON público
            assertThat(json).doesNotContain("\"d\":");
            assertThat(json).doesNotContain("\"p\":");
            assertThat(json).doesNotContain("\"q\":");
            assertThat(json).doesNotContain("\"dp\":");
            assertThat(json).doesNotContain("\"dq\":");
            assertThat(json).doesNotContain("\"qi\":");
            assertThat(json).doesNotContain("\"dmp1\":");
            assertThat(json).doesNotContain("\"dmq1\":");
        }

        @Test
        @DisplayName("La clave activa permite firmar y verificar datos criptográficos con SHA256withRSA")
        void activeKeyCanSignAndVerifyData() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            byte[] data = "Depósitos Judiciales CSJ Ayacucho 2026".getBytes();
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(provider.getActivePrivateKey());
            signer.update(data);
            byte[] signature = signer.sign();

            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(provider.getActivePublicKey());
            verifier.update(data);
            assertThat(verifier.verify(signature)).isTrue();
        }

        @Test
        @DisplayName("Una rotación fallida no altera el estado de la clave activa ni el conjunto público")
        void failedRotationDoesNotMutateState() {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-initial");
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);
            String originalActiveKid = provider.getActiveKeyId();

            assertThatThrownBy(() -> provider.rotateKey((RSAKey) null))
                    .isInstanceOf(IllegalArgumentException.class);

            assertThat(provider.getActiveKeyId()).isEqualTo(originalActiveKid);
            assertThat(provider.getPublicJwkSet().getKeys()).hasSize(1);
        }
    }

    // =========================================================================
    // 5. CONCURRENCIA MULTI-HILO
    // =========================================================================
    @Nested
    @DisplayName("5. Concurrencia y acceso multi-hilo")
    class ConcurrencyTests {

        @Test
        @DisplayName("Lecturas concurrentes durante rotaciones mantienen siempre un estado coherente")
        void concurrentReadsAndRotationsMaintainConsistency() throws Exception {
            RsaKeyProperties props = new RsaKeyProperties();
            props.setKeyId("key-conc-0");
            props.setGracePeriodMinutes(20);
            MockEnvironment env = new MockEnvironment();

            RsaKeyProvider provider = new RsaKeyProvider(props, env);

            int readersCount = 6;
            int iterationsPerReader = 100;
            ExecutorService executor = Executors.newFixedThreadPool(readersCount + 1);
            CountDownLatch startLatch = new CountDownLatch(1);
            AtomicInteger successfulReads = new AtomicInteger(0);
            List<Future<?>> readerFutures = new ArrayList<>();

            // 6 hilos lectores
            for (int i = 0; i < readersCount; i++) {
                readerFutures.add(executor.submit(() -> {
                    startLatch.await();
                    for (int j = 0; j < iterationsPerReader; j++) {
                        String kid = provider.getActiveKeyId();
                        RSAPublicKey pub = provider.getActivePublicKey();
                        RSAPrivateKey priv = provider.getActivePrivateKey();
                        JWKSet jwks = provider.getPublicJwkSet();

                        assertThat(kid).isNotBlank();
                        assertThat(pub).isNotNull();
                        assertThat(priv).isNotNull();
                        assertThat(jwks.getKeys()).isNotEmpty();

                        List<String> jwkKids = jwks.getKeys().stream().map(JWK::getKeyID).toList();
                        assertThat(jwkKids).contains(kid);
                        assertThat(jwkKids).doesNotHaveDuplicates();

                        for (JWK key : jwks.getKeys()) {
                            assertThat(key.isPrivate()).isFalse();
                        }

                        successfulReads.incrementAndGet();
                    }
                    return null;
                }));
            }

            // 1 hilo escritor que rota claves
            Future<?> writerFuture = executor.submit(() -> {
                startLatch.await();
                for (int r = 1; r <= 10; r++) {
                    provider.rotateKey("key-conc-" + r);
                }
                return null;
            });

            startLatch.countDown();

            writerFuture.get(10, TimeUnit.SECONDS);
            for (Future<?> f : readerFutures) {
                f.get(10, TimeUnit.SECONDS);
            }
            executor.shutdown();

            assertThat(successfulReads.get()).isEqualTo(readersCount * iterationsPerReader);
            assertThat(provider.getActiveKeyId()).isEqualTo("key-conc-10");
            assertThat(provider.getPublicJwkSet().getKeys().get(0).getKeyID()).isEqualTo("key-conc-10");
        }
    }
}
