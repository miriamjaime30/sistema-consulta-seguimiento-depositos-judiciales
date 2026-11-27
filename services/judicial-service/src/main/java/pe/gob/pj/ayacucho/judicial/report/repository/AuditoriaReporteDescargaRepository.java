package pe.gob.pj.ayacucho.judicial.report.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;

import java.util.List;
import java.util.UUID;

@Repository
public interface AuditoriaReporteDescargaRepository extends JpaRepository<AuditoriaReporteDescarga, Long> {
    List<AuditoriaReporteDescarga> findByIdUsuarioOrderByFechaDescargaDesc(UUID idUsuario);
}
