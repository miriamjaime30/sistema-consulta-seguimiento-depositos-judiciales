package pe.gob.pj.ayacucho.identity.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import pe.gob.pj.ayacucho.identity.domain.Permiso;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas Data JPA para la consulta normalizada de autenticación en {@link UsuarioRepository} (TASK-ID-11).
 * <p>
 * Nota: se ejecuta contra H2 en modo PostgreSQL para validar la sintaxis JPQL ({@code LOWER(...)})
 * y la hidratación anticipada ({@code LEFT JOIN FETCH}) de roles y permisos sin N+1.
 */
@DataJpaTest
@ActiveProfiles("test")
@DisplayName("Pruebas Data JPA: UsuarioRepository#findByNormalizedIdentifierWithRolesAndPermissions")
class UsuarioRepositoryAuthQueryTest {

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Test
    @DisplayName("Encuentra usuario de forma insensible a mayúsculas por username o correo e hidrata roles/permisos sin N+1")
    void encuentraPorUsernameOCorreoInsensibleAMayusculasEHidrataGrafoRbac() {
        Permiso pValidar = new Permiso("DEPOSITO_VALIDAR", "Validar depósito", "JUDICIAL");
        Permiso pReporte = new Permiso("REPORTE_CONSULTAR", "Consultar reporte", "REPORTES");
        entityManager.persist(pValidar);
        entityManager.persist(pReporte);

        Rol rolValidador = new Rol("PERSONAL_VALIDADOR", "Rol validador");
        rolValidador.addPermiso(pValidar);
        rolValidador.addPermiso(pReporte);
        entityManager.persist(rolValidador);

        Usuario usuario = new Usuario(
                "María",
                "Valenzuela",
                "MValenzuela",
                "Validador@Example.Test",
                "$argon2id$v=19$m=65536,t=3,p=1$salt$hash"
        );
        usuario.addRol(rolValidador);
        usuarioRepository.saveAndFlush(usuario);
        entityManager.clear();

        // 1. Búsqueda por username normalizado en minúsculas
        Optional<Usuario> foundByUsername =
                usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("mvalenzuela");
        assertThat(foundByUsername).isPresent();

        // Desasociar del contexto de persistencia para comprobar que roles y permisos ya están cargados en memoria
        Usuario detachedFromUsername = foundByUsername.get();
        entityManager.detach(detachedFromUsername);
        assertThat(detachedFromUsername.getRoles()).hasSize(1);
        Rol loadedRole = detachedFromUsername.getRoles().iterator().next();
        assertThat(loadedRole.getNombreRol()).isEqualTo("PERSONAL_VALIDADOR");
        assertThat(loadedRole.getPermisos())
                .extracting(Permiso::getCodigoPermiso)
                .containsExactlyInAnyOrder("DEPOSITO_VALIDAR", "REPORTE_CONSULTAR");

        entityManager.clear();

        // 2. Búsqueda por correo normalizado en minúsculas
        Optional<Usuario> foundByCorreo =
                usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("validador@example.test");
        assertThat(foundByCorreo).isPresent();
        assertThat(foundByCorreo.get().getUsername()).isEqualTo("MValenzuela");

        // 3. Usuario inexistente devuelve vacío
        assertThat(usuarioRepository.findByNormalizedIdentifierWithRolesAndPermissions("inexistente"))
                .isEmpty();

        // 4. Métodos case-insensitive agregados para TASK-ID-15 (H-ID11-04)
        assertThat(usuarioRepository.existsByUsernameIgnoreCase("mvalenzuela")).isTrue();
        assertThat(usuarioRepository.existsByUsernameIgnoreCase("MVALENZUELA")).isTrue();
        assertThat(usuarioRepository.existsByCorreoIgnoreCase("validador@example.test")).isTrue();
        assertThat(usuarioRepository.existsByCorreoIgnoreCase("VALIDADOR@EXAMPLE.TEST")).isTrue();
        assertThat(usuarioRepository.existsByUsernameIgnoreCase("noexiste")).isFalse();
        assertThat(usuarioRepository.existsByCorreoIgnoreCase("noexiste@example.test")).isFalse();

        // 5. countActiveAdministrators
        assertThat(usuarioRepository.countActiveAdministrators()).isZero();

        Rol rolAdmin = new Rol("ADMINISTRADOR", "Admin role");
        entityManager.persist(rolAdmin);
        Usuario admin = new Usuario("Admin", "Root", "admin.root", "fixture-user-005@example.test", "hash");
        admin.addRol(rolAdmin);
        usuarioRepository.saveAndFlush(admin);

        assertThat(usuarioRepository.countActiveAdministrators()).isEqualTo(1L);

        // Si el admin está inactivo, no debe contarse como activo
        admin.setEstado(false);
        usuarioRepository.saveAndFlush(admin);
        assertThat(usuarioRepository.countActiveAdministrators()).isZero();
    }
}
