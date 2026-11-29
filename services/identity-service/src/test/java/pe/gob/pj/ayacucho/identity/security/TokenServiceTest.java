package pe.gob.pj.ayacucho.identity.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.access.AccessDeniedException;
import pe.gob.pj.ayacucho.identity.config.JwtProperties;
import pe.gob.pj.ayacucho.identity.config.RsaKeyProperties;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.RefreshToken;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.response.TokenResponse;
import pe.gob.pj.ayacucho.identity.exception.InvalidTokenException;
import pe.gob.pj.ayacucho.identity.exception.TokenCompromisedException;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.RSAPrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Pruebas unitarias completas para {@link TokenServiceImpl}.
 * <p>
 * Verifica emisión de Access Tokens RS256, Refresh Tokens de 64 caracteres hex,
 * rotación con persistencia de relación reemplazado_por, detección de reúso
 * malicioso con revocación masiva (CA-03.2), revocación de sesiones y validación utilitaria.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: TokenService (DT-07, TASK-ID-08)")
class TokenServiceTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    private RsaKeyProvider rsaKeyProvider;
    private JwtProperties jwtProperties;
    private Clock fixedClock;
    private TokenServiceImpl tokenService;

    private static final Instant NOW = Instant.parse("2026-11-17T14:30:00Z");
    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String ACTIVE_KID = "identity-2026-v1";

    private Usuario usuario;
    private Rol rolValidador;
    private Permiso permisoValidar;
    private Permiso permisoConsultar;

    @BeforeEach
    void setUp() {
        fixedClock = Clock.fixed(NOW, ZoneOffset.UTC);

        RsaKeyProperties rsaProps = new RsaKeyProperties();
        rsaProps.setKeyId(ACTIVE_KID);
        rsaProps.setGracePeriodMinutes(20);

        MockEnvironment env = new MockEnvironment();
        rsaKeyProvider = new RsaKeyProvider(rsaProps, env, fixedClock);

        jwtProperties = new JwtProperties();
        jwtProperties.setIssuer(ISSUER);
        jwtProperties.setAccessTokenExpirationSeconds(900);
        jwtProperties.setRefreshTokenExpirationDays(7);

        tokenService = new TokenServiceImpl(refreshTokenRepository, rsaKeyProvider, jwtProperties, fixedClock);

        // Modelo de dominio para pruebas
        usuario = new Usuario("María", "Valenzuela Alarcón", "mvalenzuela", "validador@example.test", "hash_pw");
        usuario.setIdUsuario(UUID.randomUUID());
        usuario.setEstado(true);

        rolValidador = new Rol("PERSONAL_VALIDADOR", "Validador judicial");
        permisoValidar = new Permiso("DEPOSITO_VALIDAR", "Validar depósitos", "JUDICIAL");
        permisoConsultar = new Permiso("REPORTE_CONSULTAR", "Consultar reportes", "REPORTES");

        rolValidador.addPermiso(permisoValidar);
        rolValidador.addPermiso(permisoConsultar);
        usuario.addRol(rolValidador);
    }

    private String calculateSha256(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    private String generateRawRefreshTokenFixture() {
        byte[] tokenBytes = new byte[32];
        new SecureRandom().nextBytes(tokenBytes);
        return HexFormat.of().formatHex(tokenBytes);
    }

    // =========================================================================
    // 1. Emisión de Access Token y Refresh Token (generateTokens)
    // =========================================================================

    @Nested
    @DisplayName("1. Emisión inicial de tokens (generateTokens)")
    class GenerateTokensTests {

        @Test
        @DisplayName("Emisión exitosa: estructura de respuesta y propiedades de tokens")
        void generateTokensSuccess() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            TokenResponse response = tokenService.generateTokens(usuario, "192.168.1.100", "Mozilla/5.0");

            assertThat(response).isNotNull();
            assertThat(response.tokenType()).isEqualTo("Bearer");
            assertThat(response.expiresIn()).isEqualTo(900L);
            assertThat(response.accessToken()).isNotBlank();
            assertThat(response.refreshToken()).hasSize(64).matches("^[0-9a-f]{64}$");

            // Verificar que se persistió el Refresh Token con el hash SHA-256 (no el plano)
            ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
            verify(refreshTokenRepository).save(captor.capture());
            RefreshToken savedRt = captor.getValue();

            assertThat(savedRt.getUsuario()).isEqualTo(usuario);
            assertThat(savedRt.isRevocado()).isFalse();
            assertThat(savedRt.getExpiraEn()).isEqualTo(NOW.plus(7, ChronoUnit.DAYS));
            assertThat(savedRt.getCreadoPorIp()).isEqualTo("192.168.1.100");
            assertThat(savedRt.getUserAgent()).isEqualTo("Mozilla/5.0");

            String expectedHash = calculateSha256(response.refreshToken());
            assertThat(savedRt.getTokenHash()).isEqualTo(expectedHash);
            assertThat(savedRt.getTokenHash()).isNotEqualTo(response.refreshToken());
        }

        @Test
        @DisplayName("Access Token: encabezado JOSE, algoritmo RS256, kid y firma válida")
        void accessTokenHeaderAndSignature() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            TokenResponse response = tokenService.generateTokens(usuario, null, null);
            SignedJWT jwt = SignedJWT.parse(response.accessToken());

            assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.RS256);
            assertThat(jwt.getHeader().getType()).isEqualTo(JOSEObjectType.JWT);
            assertThat(jwt.getHeader().getKeyID()).isEqualTo(ACTIVE_KID);

            RSASSAVerifier verifier = new RSASSAVerifier(rsaKeyProvider.getActivePublicKey());
            assertThat(jwt.verify(verifier)).isTrue();
        }

        @Test
        @DisplayName("Access Token: claims canónicos requeridos por el SDD")
        void accessTokenClaims() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            TokenResponse response = tokenService.generateTokens(usuario, null, null);
            SignedJWT jwt = SignedJWT.parse(response.accessToken());
            JWTClaimsSet claims = jwt.getJWTClaimsSet();

            assertThat(claims.getSubject()).isEqualTo(usuario.getIdUsuario().toString());
            assertThat(claims.getIssuer()).isEqualTo(ISSUER);
            assertThat(claims.getIssueTime()).isEqualTo(Date.from(NOW));
            assertThat(claims.getExpirationTime()).isEqualTo(Date.from(NOW.plusSeconds(900)));
            assertThat(claims.getJWTID()).isNotNull();

            assertThat(claims.getStringClaim("username")).isEqualTo("mvalenzuela");
            assertThat(claims.getStringClaim("correo")).isEqualTo("validador@example.test");

            List<String> roles = claims.getStringListClaim("roles");
            assertThat(roles).containsExactly("PERSONAL_VALIDADOR");

            List<String> authorities = claims.getStringListClaim("authorities");
            assertThat(authorities).containsExactlyInAnyOrder("DEPOSITO_VALIDAR", "REPORTE_CONSULTAR");

            // Verificar ausencia estricta de claims no permitidos o sensibles
            assertThat(claims.getClaim("password")).isNull();
            assertThat(claims.getClaim("passwordHash")).isNull();
            assertThat(claims.getClaim("dni")).isNull();
            assertThat(claims.getClaim("juzgadoId")).isNull();
            assertThat(claims.getClaim("nombreCompleto")).isNull();
            assertThat(claims.getClaim("email")).isNull();
            assertThat(claims.getClaim("rol")).isNull();
        }

        @Test
        @DisplayName("Access Token emite authorities de revocación según rol sin mezclar solicitar y validar")
        void accessTokenEmitsAssociationRevocationAuthoritiesByRole() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            Usuario personalJudicial = new Usuario("Juan", "Perez", "jperez_jud", "jperez@example.test", "hash");
            personalJudicial.setIdUsuario(UUID.randomUUID());
            personalJudicial.setEstado(true);
            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");
            rolJudicial.addPermiso(new Permiso("ASOCIACION_CONSULTAR", "Consultar asociaciones", "JUDICIAL"));
            rolJudicial.addPermiso(new Permiso("ASOCIACION_REVOCAR_SOLICITAR", "Solicitar revocación", "JUDICIAL"));
            personalJudicial.addRol(rolJudicial);

            rolValidador.addPermiso(new Permiso("ASOCIACION_CONSULTAR", "Consultar asociaciones", "JUDICIAL"));
            rolValidador.addPermiso(new Permiso("ASOCIACION_REVOCAR_VALIDAR", "Validar revocación", "JUDICIAL"));

            JWTClaimsSet claimsJudicial = SignedJWT.parse(
                    tokenService.generateTokens(personalJudicial, null, null).accessToken()).getJWTClaimsSet();
            assertThat(claimsJudicial.getStringListClaim("authorities"))
                    .containsExactlyInAnyOrder("ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR")
                    .doesNotContain("ASOCIACION_REVOCAR_VALIDAR");

            JWTClaimsSet claimsValidador = SignedJWT.parse(
                    tokenService.generateTokens(usuario, null, null).accessToken()).getJWTClaimsSet();
            assertThat(claimsValidador.getStringListClaim("authorities"))
                    .containsExactlyInAnyOrder(
                            "DEPOSITO_VALIDAR", "REPORTE_CONSULTAR",
                            "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR")
                    .doesNotContain("ASOCIACION_REVOCAR_SOLICITAR");
        }

        @Test
        @DisplayName("Rechaza emitir tokens si el usuario es nulo, no tiene ID o está inactivo")
        void rejectInvalidUser() {
            assertThatThrownBy(() -> tokenService.generateTokens(null, null, null))
                    .isInstanceOf(IllegalArgumentException.class);

            Usuario sinId = new Usuario("A", "B", "user", "a@example.test", "pw");
            assertThatThrownBy(() -> tokenService.generateTokens(sinId, null, null))
                    .isInstanceOf(IllegalArgumentException.class);

            usuario.setEstado(false);
            assertThatThrownBy(() -> tokenService.generateTokens(usuario, null, null))
                    .isInstanceOf(InvalidTokenException.class);
        }
    }

    // =========================================================================
    // 2. Rotación de Tokens (rotateTokens)
    // =========================================================================

    @Nested
    @DisplayName("2. Rotación de tokens (rotateTokens)")
    class RotateTokensTests {

        @Test
        @DisplayName("Rotación exitosa: revoca anterior, asigna reemplazado_por y emite nuevo par")
        void rotateTokensSuccess() throws Exception {
            String rawTokenViejo = generateRawRefreshTokenFixture();
            String hashViejo = calculateSha256(rawTokenViejo);

            UUID oldTokenId = UUID.randomUUID();
            UUID newTokenId = UUID.randomUUID();

            RefreshToken tokenViejo = new RefreshToken(usuario, hashViejo, NOW.plus(7, ChronoUnit.DAYS), "10.0.0.1", "Chrome");
            tokenViejo.setIdRefreshToken(oldTokenId);

            when(refreshTokenRepository.findByTokenHashWithLock(hashViejo)).thenReturn(Optional.of(tokenViejo));
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
                RefreshToken rt = inv.getArgument(0);
                if (rt != tokenViejo && rt.getIdRefreshToken() == null) {
                    rt.setIdRefreshToken(newTokenId);
                }
                return rt;
            });

            TokenResponse response = tokenService.rotateTokens(rawTokenViejo, "10.0.0.2", "Firefox");

            assertThat(response).isNotNull();
            assertThat(response.refreshToken()).isNotEqualTo(rawTokenViejo);
            assertThat(response.accessToken()).isNotBlank();

            // Verificar que el token viejo quedó revocado y enlazado con reemplazado_por
            assertThat(tokenViejo.isRevocado()).isTrue();
            assertThat(tokenViejo.getReemplazadoPor()).isEqualTo(newTokenId);

            // Verificar que se guardó el nuevo token y el token viejo actualizado
            verify(refreshTokenRepository, atLeast(2)).save(any(RefreshToken.class));
        }

        @Test
        @DisplayName("Detección de reúso malicioso (CA-03.2): revoca todas las sesiones y lanza TokenCompromisedException")
        void reuseOfRevokedTokenTriggersFullRevocation() throws Exception {
            String rawTokenReusado = generateRawRefreshTokenFixture();
            String hash = calculateSha256(rawTokenReusado);

            RefreshToken tokenYaRevocado = new RefreshToken(usuario, hash, NOW.plus(5, ChronoUnit.DAYS), "1.1.1.1", "Agent");
            tokenYaRevocado.setRevocado(true);

            when(refreshTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(tokenYaRevocado));

            assertThatThrownBy(() -> tokenService.rotateTokens(rawTokenReusado, "2.2.2.2", "Hacker"))
                    .isInstanceOf(TokenCompromisedException.class)
                    .hasMessageContaining("reutilización maliciosa")
                    .hasMessageNotContaining(rawTokenReusado)
                    .hasMessageNotContaining(hash);

            // Debe revocar masivamente todas las sesiones activas del usuario
            verify(refreshTokenRepository).revokeAllActiveTokensByUsuarioId(usuario.getIdUsuario());
            // No debe emitir ni persistir un nuevo token
            verify(refreshTokenRepository, never()).save(argThat(rt -> rt != tokenYaRevocado));
        }

        @Test
        @DisplayName("Token expirado con expiraEn anterior a now (CA-03.3): marca revocado y lanza InvalidTokenException")
        void expiredTokenBeforeNowIsRevokedAndRejected() throws Exception {
            String rawExpirado = "aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899";
            String hash = calculateSha256(rawExpirado);

            RefreshToken tokenExpirado = new RefreshToken(usuario, hash, NOW.minusSeconds(10), "1.1.1.1", "Agent");

            when(refreshTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(tokenExpirado));

            assertThatThrownBy(() -> tokenService.rotateTokens(rawExpirado, "1.1.1.1", "Agent"))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("expirado");

            assertThat(tokenExpirado.isRevocado()).isTrue();
            verify(refreshTokenRepository).save(tokenExpirado);
        }

        @Test
        @DisplayName("Token con expiraEn exactamente igual a now (H-MEN-01): marca revocado y lanza InvalidTokenException")
        void expiredTokenExactlyAtNowIsRevokedAndRejected() throws Exception {
            String rawExpiradoExacto = "ccddeeff00112233445566778899aabbccddeeff00112233445566778899aabb";
            String hash = calculateSha256(rawExpiradoExacto);

            // expiraEn es exactamente NOW (expiraEn <= now)
            RefreshToken tokenExpiradoExacto = new RefreshToken(usuario, hash, NOW, "1.1.1.1", "Agent");

            when(refreshTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.of(tokenExpiradoExacto));

            assertThatThrownBy(() -> tokenService.rotateTokens(rawExpiradoExacto, "1.1.1.1", "Agent"))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("expirado");

            assertThat(tokenExpiradoExacto.isRevocado()).isTrue();
            verify(refreshTokenRepository).save(tokenExpiradoExacto);
        }

        @Test
        @DisplayName("Token no encontrado en base de datos: lanza InvalidTokenException")
        void tokenNotFound() throws Exception {
            String rawInexistente = "1234567890123456789012345678901234567890123456789012345678901234";
            String hash = calculateSha256(rawInexistente);

            when(refreshTokenRepository.findByTokenHashWithLock(hash)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> tokenService.rotateTokens(rawInexistente, null, null))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("no encontrado o inválido");
        }

        @Test
        @DisplayName("Entrada nula o vacía: lanza InvalidTokenException sin consultar base de datos")
        void rejectEmptyTokens() {
            assertThatThrownBy(() -> tokenService.rotateTokens(null, null, null))
                    .isInstanceOf(InvalidTokenException.class);

            assertThatThrownBy(() -> tokenService.rotateTokens("   ", null, null))
                    .isInstanceOf(InvalidTokenException.class);

            verifyNoInteractions(refreshTokenRepository);
        }
    }

    // =========================================================================
    // 3. Revocación de sesiones (revokeToken / revokeAllUserTokens)
    // =========================================================================

    @Nested
    @DisplayName("3. Revocación de sesiones")
    class RevocationTests {

        @Test
        @DisplayName("revokeToken: revoca token activo individual")
        void revokeSingleToken() throws Exception {
            String raw = "aabbcc00112233445566778899aabbcc00112233445566778899aabbcc00112233";
            String hash = calculateSha256(raw);

            RefreshToken token = new RefreshToken(usuario, hash, NOW.plus(7, ChronoUnit.DAYS), "ip", "ua");
            when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(token));

            tokenService.revokeToken(raw);

            assertThat(token.isRevocado()).isTrue();
            verify(refreshTokenRepository).save(token);
        }

        @Test
        @DisplayName("revokeToken: ignora tokens ya revocados o inexistentes")
        void revokeAlreadyRevokedOrNotFound() throws Exception {
            String raw = "aabbcc00112233445566778899aabbcc00112233445566778899aabbcc00112233";
            String hash = calculateSha256(raw);

            RefreshToken revocado = new RefreshToken(usuario, hash, NOW.plus(7, ChronoUnit.DAYS), "ip", "ua");
            revocado.setRevocado(true);
            when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(revocado));

            tokenService.revokeToken(raw);
            verify(refreshTokenRepository, never()).save(revocado);

            when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.empty());
            tokenService.revokeToken(raw);
            // No lanza excepción
        }

        @Test
        @DisplayName("revokeAllUserTokens: ejecuta revocación masiva por usuarioId")
        void revokeAllSessionsForUser() {
            UUID userId = UUID.randomUUID();
            when(refreshTokenRepository.revokeAllActiveTokensByUsuarioId(userId)).thenReturn(3);

            tokenService.revokeAllUserTokens(userId);

            verify(refreshTokenRepository).revokeAllActiveTokensByUsuarioId(userId);
        }

        @Test
        @DisplayName("revokeAllUserTokens: rechaza usuarioId nulo")
        void revokeAllWithNullUser() {
            assertThatThrownBy(() -> tokenService.revokeAllUserTokens(null))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("revokeTokenForUser: revoca el refresh token cuando pertenece al usuario autenticado (TASK-RBAC-02 §2.5)")
        void revokeTokenForUserRevokesOwnToken() throws Exception {
            String raw = "ccddee00112233445566778899ccddee00112233445566778899ccddee00112233";
            String hash = calculateSha256(raw);

            RefreshToken token = new RefreshToken(usuario, hash, NOW.plus(7, ChronoUnit.DAYS), "ip", "ua");
            when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(token));

            tokenService.revokeTokenForUser(raw, usuario.getIdUsuario());

            assertThat(token.isRevocado()).isTrue();
            verify(refreshTokenRepository).save(token);
        }

        @Test
        @DisplayName("revokeTokenForUser: rechaza con AccessDeniedException y NO revoca cuando el refresh token pertenece a otro usuario")
        void revokeTokenForUserRejectsForeignTokenWithoutRevoking() throws Exception {
            String raw = "ffeedd00112233445566778899ffeedd00112233445566778899ffeedd00112233";
            String hash = calculateSha256(raw);
            UUID actorAjeno = UUID.randomUUID();

            RefreshToken token = new RefreshToken(usuario, hash, NOW.plus(7, ChronoUnit.DAYS), "ip", "ua");
            when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(token));

            assertThatThrownBy(() -> tokenService.revokeTokenForUser(raw, actorAjeno))
                    .isInstanceOf(AccessDeniedException.class);

            assertThat(token.isRevocado()).isFalse();
            verify(refreshTokenRepository, never()).save(any());
        }
    }

    // =========================================================================
    // 4. Validación y Parseo de Access Tokens (validateAndParseAccessToken)
    // =========================================================================

    @Nested
    @DisplayName("4. Validación y parseo de Access Tokens")
    class ValidateAccessTokenTests {

        @Test
        @DisplayName("Valida exitosamente un Access Token legítimo emitido por el servicio")
        void validateValidAccessToken() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);
            JWTClaimsSet claims = tokenService.validateAndParseAccessToken(tokenResponse.accessToken());

            assertThat(claims).isNotNull();
            assertThat(claims.getSubject()).isEqualTo(usuario.getIdUsuario().toString());
            assertThat(claims.getIssuer()).isEqualTo(ISSUER);
            assertThat(claims.getStringClaim("username")).isEqualTo("mvalenzuela");
            assertThat(claims.getStringClaim("correo")).isEqualTo("validador@example.test");
        }

        @Test
        @DisplayName("JWT emitido incluye EXPEDIENTE_CONSULTAR para roles judiciales y lo excluye de ADMINISTRADOR (TASK-RBAC-02 §2.3)")
        void accessTokenClaimsIncludeExpedienteConsultarOnlyForJudicialRoles() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            Permiso expConsultar = new Permiso("EXPEDIENTE_CONSULTAR", "Consultar expedientes", "EXPEDIENTES");
            rolValidador.addPermiso(expConsultar);

            Usuario personalJudicial = new Usuario("Juan", "Pérez Quispe", "jperez", "judicial@example.test", "hash_pw");
            personalJudicial.setIdUsuario(UUID.randomUUID());
            personalJudicial.setEstado(true);
            Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal judicial");
            rolJudicial.addPermiso(new Permiso("DEPOSITO_REGISTRAR", "Registrar depósitos", "JUDICIAL"));
            rolJudicial.addPermiso(new Permiso("REPORTE_CONSULTAR", "Consultar reportes", "REPORTES"));
            rolJudicial.addPermiso(expConsultar);
            personalJudicial.addRol(rolJudicial);

            Usuario admin = new Usuario("Carlos", "Rojas Mendoza", "admin_user", "admin@example.test", "hash_pw");
            admin.setIdUsuario(UUID.randomUUID());
            admin.setEstado(true);
            Rol rolAdmin = new Rol("ADMINISTRADOR", "Administrador");
            rolAdmin.addPermiso(new Permiso("USUARIO_CREAR", "Crear usuarios", "IDENTIDAD"));
            rolAdmin.addPermiso(new Permiso("USUARIO_MODIFICAR", "Modificar usuarios", "IDENTIDAD"));
            admin.addRol(rolAdmin);

            JWTClaimsSet validadorClaims = tokenService.validateAndParseAccessToken(
                    tokenService.generateTokens(usuario, null, null).accessToken());
            JWTClaimsSet judicialClaims = tokenService.validateAndParseAccessToken(
                    tokenService.generateTokens(personalJudicial, null, null).accessToken());
            JWTClaimsSet adminClaims = tokenService.validateAndParseAccessToken(
                    tokenService.generateTokens(admin, null, null).accessToken());

            assertThat(validadorClaims.getStringListClaim("authorities"))
                    .containsExactlyInAnyOrder("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR", "REPORTE_CONSULTAR");
            assertThat(judicialClaims.getStringListClaim("authorities"))
                    .containsExactlyInAnyOrder("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "REPORTE_CONSULTAR");
            assertThat(adminClaims.getStringListClaim("authorities"))
                    .containsExactlyInAnyOrder("USUARIO_CREAR", "USUARIO_MODIFICAR")
                    .doesNotContain("EXPEDIENTE_CONSULTAR", "DEPOSITO_REGISTRAR", "DEPOSITO_VALIDAR", "REPORTE_CONSULTAR");
        }

        @Test
        @DisplayName("Rechaza token con firma alterada o corrupta")
        void rejectInvalidSignature() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);

            // Firmar los mismos claims con otra clave RSA diferente
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            RSAPrivateKey alienPrivateKey = (RSAPrivateKey) kpg.generateKeyPair().getPrivate();

            SignedJWT originalJwt = SignedJWT.parse(tokenResponse.accessToken());
            SignedJWT forgedJwt = new SignedJWT(originalJwt.getHeader(), originalJwt.getJWTClaimsSet());
            forgedJwt.sign(new RSASSASigner(alienPrivateKey));

            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken(forgedJwt.serialize()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("Firma criptográfica");
        }

        @Test
        @DisplayName("Rechaza token con algoritmo no permitido (ej. HS256)")
        void rejectNonRs256Algorithm() throws Exception {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.HS256)
                    .type(JOSEObjectType.JWT)
                    .keyID(ACTIVE_KID)
                    .build();

            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER)
                    .subject(UUID.randomUUID().toString())
                    .build();

            SignedJWT hsJwt = new SignedJWT(header, claims);
            hsJwt.sign(new MACSigner("0123456789012345678901234567890123456789"));

            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken(hsJwt.serialize()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("Algoritmo criptográfico no permitido");
        }

        @Test
        @DisplayName("Rechaza Access Token con exp anterior a now (now > exp)")
        void rejectAccessTokenExpiredBeforeNow() {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);

            // Adelantar el reloj 901 segundos en el verificador (exp = NOW + 900s, por tanto exp < now)
            Clock futureClock = Clock.fixed(NOW.plusSeconds(901), ZoneOffset.UTC);
            TokenServiceImpl futureVerifier = new TokenServiceImpl(refreshTokenRepository, rsaKeyProvider, jwtProperties, futureClock);

            assertThatThrownBy(() -> futureVerifier.validateAndParseAccessToken(tokenResponse.accessToken()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("ha expirado");
        }

        @Test
        @DisplayName("Rechaza Access Token con exp exactamente igual a now (now == exp, H-MEN-02)")
        void rejectAccessTokenExpiredExactlyAtNow() {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);

            // Reloj fijado exactamente en el instante de expiración (NOW + 900s)
            Clock exactExpClock = Clock.fixed(NOW.plusSeconds(900), ZoneOffset.UTC);
            TokenServiceImpl exactVerifier = new TokenServiceImpl(refreshTokenRepository, rsaKeyProvider, jwtProperties, exactExpClock);

            assertThatThrownBy(() -> exactVerifier.validateAndParseAccessToken(tokenResponse.accessToken()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("ha expirado");
        }

        @Test
        @DisplayName("Acepta Access Token con exp posterior a now (now < exp)")
        void acceptAccessTokenValidBeforeExp() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);

            // Reloj fijado 1 segundo antes de la expiración (NOW + 899s)
            Clock validClock = Clock.fixed(NOW.plusSeconds(899), ZoneOffset.UTC);
            TokenServiceImpl validVerifier = new TokenServiceImpl(refreshTokenRepository, rsaKeyProvider, jwtProperties, validClock);

            JWTClaimsSet claims = validVerifier.validateAndParseAccessToken(tokenResponse.accessToken());
            assertThat(claims).isNotNull();
            assertThat(claims.getSubject()).isEqualTo(usuario.getIdUsuario().toString());
            assertThat(claims.getIssueTime()).isEqualTo(Date.from(NOW));
            assertThat(claims.getExpirationTime()).isEqualTo(Date.from(NOW.plusSeconds(900)));
        }

        @Test
        @DisplayName("Rechaza token con emisor (issuer) diferente")
        void rejectWrongIssuer() {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));
            TokenResponse tokenResponse = tokenService.generateTokens(usuario, null, null);

            JwtProperties alienJwtProps = new JwtProperties();
            alienJwtProps.setIssuer("https://alien.issuer.org");
            TokenServiceImpl alienVerifier = new TokenServiceImpl(refreshTokenRepository, rsaKeyProvider, alienJwtProps, fixedClock);

            assertThatThrownBy(() -> alienVerifier.validateAndParseAccessToken(tokenResponse.accessToken()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("Emisor inválido");
        }

        @Test
        @DisplayName("Rechaza token con 'kid' desconocido")
        void rejectUnknownKid() throws Exception {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .type(JOSEObjectType.JWT)
                    .keyID("kid-fantasma-no-existente")
                    .build();

            JWTClaimsSet claims = new JWTClaimsSet.Builder()
                    .issuer(ISSUER)
                    .subject(usuario.getIdUsuario().toString())
                    .expirationTime(Date.from(NOW.plusSeconds(300)))
                    .claim("username", "test")
                    .claim("correo", "test@example.test")
                    .claim("roles", List.of("ADMINISTRADOR"))
                    .claim("authorities", List.of("USUARIO_CREAR"))
                    .jwtID(UUID.randomUUID().toString())
                    .build();

            SignedJWT jwt = new SignedJWT(header, claims);
            jwt.sign(new RSASSASigner(rsaKeyProvider.getActivePrivateKey()));

            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken(jwt.serialize()))
                    .isInstanceOf(InvalidTokenException.class)
                    .hasMessageContaining("No se encontró clave pública vigente para el identificador 'kid'");
        }

        @Test
        @DisplayName("Soporte de rotación: valida token firmado con clave en período de gracia (20 min)")
        void validateTokenWithRotatedGraceKey() throws Exception {
            when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> inv.getArgument(0));

            // 1. Emitir token con la clave inicial (ACTIVE_KID = "identity-2026-v1")
            TokenResponse response = tokenService.generateTokens(usuario, null, null);
            String tokenConClaveVieja = response.accessToken();

            // 2. Rotar la clave activa a "identity-2026-v2"
            RSAKey nuevaClave = rsaKeyProvider.rotateKey("identity-2026-v2");
            assertThat(rsaKeyProvider.getActiveKeyId()).isEqualTo("identity-2026-v2");

            // 3. El token emitido con la clave anterior ("identity-2026-v1") debe seguir siendo válido
            // porque la clave anterior permanece en el JWKSet público durante el período de gracia (20 min)
            JWTClaimsSet claims = tokenService.validateAndParseAccessToken(tokenConClaveVieja);
            assertThat(claims.getSubject()).isEqualTo(usuario.getIdUsuario().toString());
        }

        @Test
        @DisplayName("Rechaza entradas vacías, nulas o con formato no JWT")
        void rejectMalformedInputs() {
            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken(null))
                    .isInstanceOf(InvalidTokenException.class);
            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken("   "))
                    .isInstanceOf(InvalidTokenException.class);
            assertThatThrownBy(() -> tokenService.validateAndParseAccessToken("esto.no.es.un.jwt"))
                    .isInstanceOf(InvalidTokenException.class);
        }
    }
}
