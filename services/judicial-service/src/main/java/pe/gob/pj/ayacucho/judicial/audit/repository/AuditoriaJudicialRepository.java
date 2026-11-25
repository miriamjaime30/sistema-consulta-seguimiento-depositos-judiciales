package pe.gob.pj.ayacucho.judicial.audit.repository;

import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface AuditoriaJudicialRepository extends JpaRepository<AuditoriaJudicial, Long> {
    List<AuditoriaJudicial> findByEntidadAndIdEntidadOrderByFechaOperacionDesc(String entidad, String idEntidad);
    List<AuditoriaJudicial> findByEntidadAndIdEntidadOrderByFechaOperacionAscIdAuditoriaAsc(String entidad, String idEntidad);
    List<AuditoriaJudicial> findByIdUsuarioOrderByFechaOperacionDesc(UUID idUsuario);
}
