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

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByCorreoIgnoreCase(String correo);

    Optional<Usuario> findByUsernameIgnoreCase(String username);

    Optional<Usuario> findByCorreoIgnoreCase(String correo);

    /**
     * Cuenta la cantidad de usuarios activos que poseen el rol ADMINISTRADOR.
     * Utilizado para prevenir la pérdida del último administrador activo del sistema (TASK-ID-15).
     *
     * @return número de administradores activos
     */
    @Query("SELECT COUNT(DISTINCT u) FROM Usuario u " +
            "JOIN u.usuarioRoles ur " +
            "JOIN ur.rol r " +
            "WHERE r.nombreRol = 'ADMINISTRADOR' AND u.estado = true")
    long countActiveAdministrators();

    @Query("SELECT DISTINCT u FROM Usuario u " +
            "LEFT JOIN FETCH u.usuarioRoles ur " +
            "LEFT JOIN FETCH ur.rol r " +
            "LEFT JOIN FETCH r.rolPermisos rp " +
            "LEFT JOIN FETCH rp.permiso p " +
            "WHERE u.username = :identifier OR u.correo = :identifier")
    Optional<Usuario> findByIdentifierWithRolesAndPermissions(@Param("identifier") String identifier);

    /**
     * Recupera un usuario junto con sus roles y permisos en una única consulta (sin problema N+1),
     * comparando de manera insensible a mayúsculas contra {@code username} o {@code correo} (TASK-ID-11).
     * <p>
     * Nota de unicidad: Las restricciones {@code UNIQUE} actuales del esquema V1 son sensibles a
     * mayúsculas; {@code TASK-ID-15} deberá garantizar unicidad normalizada en minúsculas al crear
     * o actualizar usuarios, así como validar el formato del {@code username} para impedir colisiones.
     *
     * @param identifier identificador normalizado en minúsculas ({@code trim().toLowerCase(Locale.ROOT)})
     * @return {@link Optional} con la entidad {@link Usuario} y su grafo RBAC hidratado
     */
    @Query("SELECT DISTINCT u FROM Usuario u " +
            "LEFT JOIN FETCH u.usuarioRoles ur " +
            "LEFT JOIN FETCH ur.rol r " +
            "LEFT JOIN FETCH r.rolPermisos rp " +
            "LEFT JOIN FETCH rp.permiso p " +
            "WHERE LOWER(u.username) = :identifier OR LOWER(u.correo) = :identifier")
    Optional<Usuario> findByNormalizedIdentifierWithRolesAndPermissions(@Param("identifier") String identifier);
}
