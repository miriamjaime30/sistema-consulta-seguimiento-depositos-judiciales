package pe.gob.pj.ayacucho.identity.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.Rol;

import java.util.Optional;

/**
 * Repositorio Spring Data JPA para la entidad 'Rol'.
 * Conforme a TASK-ID-05, RF-05 y DT-13.
 */
@Repository
public interface RolRepository extends JpaRepository<Rol, Integer> {

    Optional<Rol> findByNombreRol(String nombreRol);

    boolean existsByNombreRol(String nombreRol);

    @Query("SELECT DISTINCT r FROM Rol r LEFT JOIN FETCH r.rolPermisos rp LEFT JOIN FETCH rp.permiso WHERE r.nombreRol = :nombreRol")
    Optional<Rol> findByNombreRolWithPermisos(@Param("nombreRol") String nombreRol);
}
