package pe.gob.pj.ayacucho.judicial.change_request.repository;

import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SolicitudCambioRepository extends JpaRepository<SolicitudCambio, Long> {
    List<SolicitudCambio> findByEstadoSolicitud(EstadoSolicitud estadoSolicitud);
    List<SolicitudCambio> findByDeposito_IdDepositoOrderByFechaRegistroDesc(Long idDeposito);
}
