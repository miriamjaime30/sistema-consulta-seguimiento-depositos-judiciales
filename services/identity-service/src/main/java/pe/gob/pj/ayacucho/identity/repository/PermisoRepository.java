package pe.gob.pj.ayacucho.identity.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.Permiso;

import java.util.List;
import java.util.Optional;

/**
 * Repositorio Spring Data JPA para la entidad 'Permiso'.
 * Conforme a TASK-ID-05 y RF-05.
 */
@Repository
public interface PermisoRepository extends JpaRepository<Permiso, Integer> {

    Optional<Permiso> findByCodigoPermiso(String codigoPermiso);

    List<Permiso> findByModulo(String modulo);

    boolean existsByCodigoPermiso(String codigoPermiso);
}
