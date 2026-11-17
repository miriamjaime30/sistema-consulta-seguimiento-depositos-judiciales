package pe.gob.pj.ayacucho.identity.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;

import java.util.List;
import java.util.UUID;

/**
 * Repositorio Spring Data JPA para la entidad 'AuditoriaIdentity'.
 * Conforme a TASK-ID-05, AC-01, RNF-SEC-05 y RN-SEC-04.
 */
@Repository
public interface AuditoriaIdentityRepository extends JpaRepository<AuditoriaIdentity, Long> {

    List<AuditoriaIdentity> findByIdUsuarioOperacion(UUID idUsuarioOperacion);

    List<AuditoriaIdentity> findByEntidadAndIdEntidad(String entidad, String idEntidad);

    List<AuditoriaIdentity> findByOperacion(String operacion);
}
