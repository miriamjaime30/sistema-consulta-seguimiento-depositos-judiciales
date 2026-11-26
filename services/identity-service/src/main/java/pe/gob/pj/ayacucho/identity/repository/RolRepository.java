package pe.gob.pj.ayacucho.identity.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.Rol;

import java.util.Optional;

/**
 * Repositorio Spring Data JPA para la entidad 'Rol'.
 * Conforme a TASK-ID-05, RF-05, DT-13 y TASK-ID-15-R1.
 */
@Repository
public interface RolRepository extends JpaRepository<Rol, Integer> {

    Optional<Rol> findByNombreRol(String nombreRol);

    boolean existsByNombreRol(String nombreRol);

    @Query("SELECT DISTINCT r FROM Rol r LEFT JOIN FETCH r.rolPermisos rp LEFT JOIN FETCH rp.permiso WHERE r.nombreRol = :nombreRol")
    Optional<Rol> findByNombreRolWithPermisos(@Param("nombreRol") String nombreRol);

    /**
     * Bloqueo pesimista de escritura exclusivo (SELECT ... FOR UPDATE en PostgreSQL)
     * sobre el registro del rol para serializar transacciones concurrentes que afecten
     * la cantidad de administradores activos del sistema (TASK-ID-15-R1 FASE 3).
     *
     * @param nombreRol nombre del rol a bloquear
     * @return {@link Optional} con la entidad bloqueada
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Rol r WHERE r.nombreRol = :nombreRol")
    Optional<Rol> findByNombreRolWithLock(@Param("nombreRol") String nombreRol);
}
