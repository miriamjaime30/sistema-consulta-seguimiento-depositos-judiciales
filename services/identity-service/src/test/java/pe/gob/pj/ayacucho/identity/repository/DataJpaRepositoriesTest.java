package pe.gob.pj.ayacucho.identity.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import pe.gob.pj.ayacucho.identity.domain.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pruebas de integración Data JPA para TASK-ID-05.
 * Verifica la persistencia con entidades de asociación explícitas (H-MAY-01),
 * retención de tokens de refresco sin orphanRemoval (H-MAY-02),
 * sincronización de contexto en consultas @Modifying (H-MEN-01),
 * e inmutabilidad y desacoplamiento de AuditoriaIdentity (H-MEN-02, H-MEN-03).
 */
@DataJpaTest
@ActiveProfiles("test")
@DisplayName("Pruebas de Integración: Repositorios Spring Data JPA")
class DataJpaRepositoriesTest {

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private RolRepository rolRepository;

    @Autowired
    private PermisoRepository permisoRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    private String generateRefreshTokenHashFixture() throws Exception {
        byte[] rawTokenBytes = new byte[32];
        new SecureRandom().nextBytes(rawTokenBytes);
        String rawToken = HexFormat.of().formatHex(rawTokenBytes);
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8)));
    }

    @Autowired
    private AuditoriaIdentityRepository auditoriaIdentityRepository;

    @Test
    @DisplayName("UsuarioRepository: debe persistir y consultar usuario por username, correo o identificador con roles y permisos (H-MAY-01)")
    void usuarioRepositoryPersistsAndFindsUsers() {
        // 1. Preparar permisos y rol mediante entidades de asociación
        Permiso p1 = new Permiso("USUARIO_CREAR", "Crear usuario", "IDENTIDAD");
        Permiso p2 = new Permiso("USUARIO_MODIFICAR", "Modificar usuario", "IDENTIDAD");
        entityManager.persist(p1);
        entityManager.persist(p2);

        Rol rolAdmin = new Rol("ADMINISTRADOR", "Rol administrador");
        rolAdmin.addPermiso(p1);
        rolAdmin.addPermiso(p2);
        entityManager.persist(rolAdmin);

        // 2. Persistir usuario y asociar rol registrando asignado_por
        UUID adminId = UUID.randomUUID();
        Usuario usuario = new Usuario("Carlos", "Mendoza", "cmendoza", "cmendoza@example.test", "$argon2id$test");
        usuario.addRol(rolAdmin, adminId);
        Usuario savedUser = usuarioRepository.saveAndFlush(usuario);

        assertThat(savedUser.getIdUsuario()).isNotNull();
        assertThat(savedUser.getCreadoEn()).isNotNull();
        assertThat(savedUser.getActualizadoEn()).isNotNull();
        assertThat(savedUser.getUsuarioRoles()).hasSize(1);
        UsuarioRol ur = savedUser.getUsuarioRoles().iterator().next();
        assertThat(ur.getAsignadoPor()).isEqualTo(adminId);
        assertThat(ur.getFechaAsignacion()).isNotNull();

        // 3. Consultas por username y correo
        Optional<Usuario> byUsername = usuarioRepository.findByUsername("cmendoza");
        assertThat(byUsername).isPresent();
        assertThat(byUsername.get().getNombres()).isEqualTo("Carlos");

        Optional<Usuario> byCorreo = usuarioRepository.findByCorreo("cmendoza@example.test");
        assertThat(byCorreo).isPresent();

        assertThat(usuarioRepository.existsByUsername("cmendoza")).isTrue();
        assertThat(usuarioRepository.existsByCorreo("cmendoza@example.test")).isTrue();
        assertThat(usuarioRepository.existsByUsername("no_existe")).isFalse();

        // 4. Consulta eagerly con roles y permisos mediante JOIN FETCH en árbol de asociación
        Optional<Usuario> byIdWithRoles = usuarioRepository.findByIdentifierWithRolesAndPermissions("cmendoza");
        assertThat(byIdWithRoles).isPresent();
        assertThat(byIdWithRoles.get().getRoles()).hasSize(1);
        Rol rolObtenido = byIdWithRoles.get().getRoles().iterator().next();
        assertThat(rolObtenido.getNombreRol()).isEqualTo("ADMINISTRADOR");
        assertThat(rolObtenido.getPermisos()).hasSize(2);
    }

    @Test
    @DisplayName("UsuarioRepository: debe rechazar usernames y correos duplicados por restricción UNIQUE")
    void usuarioRepositoryEnforcesUniqueConstraints() {
        Usuario u1 = new Usuario("Rosa", "Flores", "rflores", "rflores@example.test", "hash1");
        usuarioRepository.saveAndFlush(u1);

        // Duplicado de username
        Usuario u2 = new Usuario("Rosa Maria", "Flores", "rflores", "otro@example.test", "hash2");
        assertThatThrownBy(() -> {
            usuarioRepository.saveAndFlush(u2);
        }).isInstanceOf(DataIntegrityViolationException.class);

        entityManager.clear();

        // Duplicado de correo
        Usuario u3 = new Usuario("Pedro", "Gomez", "pgomez", "rflores@example.test", "hash3");
        assertThatThrownBy(() -> {
            usuarioRepository.saveAndFlush(u3);
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("RolRepository y PermisoRepository: persistencia y catálogo por módulos")
    void rolAndPermisoRepositoriesWorkCorrectly() {
        Permiso pJudicial = new Permiso("DEPOSITO_REGISTRAR", "Registrar depósito", "JUDICIAL");
        Permiso pReportes = new Permiso("REPORTE_CONSULTAR", "Consultar reportes", "REPORTES");
        permisoRepository.save(pJudicial);
        permisoRepository.save(pReportes);

        Rol rolJudicial = new Rol("PERSONAL_JUDICIAL", "Personal de mesa de partes judicial");
        rolJudicial.addPermiso(pJudicial);
        rolJudicial.addPermiso(pReportes);
        rolRepository.saveAndFlush(rolJudicial);

        // Consultas
        Optional<Rol> byNombre = rolRepository.findByNombreRolWithPermisos("PERSONAL_JUDICIAL");
        assertThat(byNombre).isPresent();
        assertThat(byNombre.get().getPermisos()).extracting(Permiso::getCodigoPermiso)
                .containsExactlyInAnyOrder("DEPOSITO_REGISTRAR", "REPORTE_CONSULTAR");

        List<Permiso> judiciales = permisoRepository.findByModulo("JUDICIAL");
        assertThat(judiciales).hasSize(1);
        assertThat(judiciales.get(0).getCodigoPermiso()).isEqualTo("DEPOSITO_REGISTRAR");
    }

    @Test
    @DisplayName("RefreshTokenRepository: retención de tokens al retirarlos de colección (sin orphanRemoval, H-MAY-02)")
    void refreshTokenRetentionWithoutOrphanRemoval() throws Exception {
        Usuario usuario = new Usuario("Ana", "Rojas", "arojas", "arojas@example.test", "hash");
        usuario = usuarioRepository.saveAndFlush(usuario);

        String hashToken = generateRefreshTokenHashFixture();
        RefreshToken token = new RefreshToken(usuario, hashToken, Instant.now().plus(7, ChronoUnit.DAYS), "10.0.0.1", "Browser");
        usuario.addRefreshToken(token);
        usuario = usuarioRepository.saveAndFlush(usuario);

        // Retirar el token de la colección en memoria
        usuario.removeRefreshToken(token);
        usuarioRepository.saveAndFlush(usuario);

        // El token NO debe haber sido eliminado físicamente de la base de datos
        Optional<RefreshToken> tokenEnDb = refreshTokenRepository.findByTokenHash(hashToken);
        assertThat(tokenEnDb).isPresent();
        assertThat(tokenEnDb.get().getTokenHash()).isEqualTo(hashToken);
    }

    @Test
    @DisplayName("RefreshTokenRepository: revocación masiva con sincronización de contexto (@Modifying clearAutomatically, H-MEN-01)")
    void refreshTokenBulkRevocationSynchronizesPersistenceContext() throws Exception {
        Usuario usuario = new Usuario("Luis", "Torres", "ltorres", "ltorres@example.test", "hash");
        usuario = usuarioRepository.saveAndFlush(usuario);

        String hash1 = generateRefreshTokenHashFixture();
        Instant expira = Instant.now().plus(7, ChronoUnit.DAYS);
        RefreshToken token1 = new RefreshToken(usuario, hash1, expira, "192.168.1.10", "Mozilla/5.0");
        refreshTokenRepository.saveAndFlush(token1);

        // Revocación masiva: gracias a clearAutomatically = true, el contexto se limpia automáticamente
        int revocados = refreshTokenRepository.revokeAllActiveTokensByUsuario(usuario);
        assertThat(revocados).isEqualTo(1);

        // Sin invocar manualmente entityManager.clear(), la entidad consultada debe reflejar revocado = true
        Optional<RefreshToken> tokenRevocado = refreshTokenRepository.findByTokenHash(hash1);
        assertThat(tokenRevocado).isPresent();
        assertThat(tokenRevocado.get().isRevocado()).isTrue();
        assertThat(tokenRevocado.get().isActivo()).isFalse();

        // Repetir revocación masiva: no debe modificar tokens ya revocados
        int reRevocados = refreshTokenRepository.revokeAllActiveTokensByUsuario(usuario);
        assertThat(reRevocados).isZero();
    }

    @Test
    @DisplayName("AuditoriaIdentityRepository: persistencia inmutable sin FK hacia Usuario (H-MEN-02, H-MEN-03)")
    void auditoriaIdentityRepositoryPersistsWithoutForeignKey() {
        UUID idOperador = UUID.randomUUID();
        String jsonDetalles = "{\"accion\":\"LOGIN_SUCCESS\",\"ip\":\"10.0.0.1\",\"metodo\":\"password\"}";

        AuditoriaIdentity auditoria = new AuditoriaIdentity(
                idOperador,
                "jvaldivia",
                "LOGIN_EXITOSO",
                "usuario",
                idOperador.toString(),
                jsonDetalles,
                "10.0.0.1"
        );

        AuditoriaIdentity saved = auditoriaIdentityRepository.saveAndFlush(auditoria);
        assertThat(saved.getIdAuditoria()).isNotNull();
        assertThat(saved.getFechaOperacion()).isNotNull();
        assertThat(saved.getIdUsuarioOperacion()).isEqualTo(idOperador);
        assertThat(saved.getDetalles()).isEqualTo(jsonDetalles);

        // Consultas
        List<AuditoriaIdentity> porOperador = auditoriaIdentityRepository.findByIdUsuarioOperacion(idOperador);
        assertThat(porOperador).hasSize(1);
        assertThat(porOperador.get(0).getDetalles()).contains("LOGIN_SUCCESS");

        List<AuditoriaIdentity> porOperacion = auditoriaIdentityRepository.findByOperacion("LOGIN_EXITOSO");
        assertThat(porOperacion).isNotEmpty();
    }
}
