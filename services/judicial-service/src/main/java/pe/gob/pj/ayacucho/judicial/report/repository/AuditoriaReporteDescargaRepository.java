package pe.gob.pj.ayacucho.judicial.report.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;


@Repository
public interface AuditoriaReporteDescargaRepository extends JpaRepository<AuditoriaReporteDescarga, Long> {
}
