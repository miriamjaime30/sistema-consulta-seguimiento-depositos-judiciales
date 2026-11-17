package pe.gob.pj.ayacucho.identity.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.Usuario;

import java.util.Optional;
import java.util.UUID;

/**
 * Repositorio Spring Data JPA para la entidad 'Usuario'.
 * Conforme a TASK-ID-05, RF-01, RF-04, DT-04 y DT-13.
 */
@Repository
public interface UsuarioRepository extends JpaRepository<Usuario, UUID> {

    Optional<Usuario> findByUsername(String username);

    Optional<Usuario> findByCorreo(String correo);

    Optional<Usuario> findByUsernameOrCorreo(String username, String correo);

    boolean existsByUsername(String username);

    boolean existsByCorreo(String correo);

    @Query("SELECT DISTINCT u FROM Usuario u " +
            "LEFT JOIN FETCH u.usuarioRoles ur " +
            "LEFT JOIN FETCH ur.rol r " +
            "LEFT JOIN FETCH r.rolPermisos rp " +
            "LEFT JOIN FETCH rp.permiso p " +
            "WHERE u.username = :identifier OR u.correo = :identifier")
    Optional<Usuario> findByIdentifierWithRolesAndPermissions(@Param("identifier") String identifier);
}
