package pe.gob.pj.ayacucho.judicial.change_request.repository;

import jakarta.persistence.LockModeType;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SolicitudCambioRepository extends JpaRepository<SolicitudCambio, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SolicitudCambio s WHERE s.idSolicitudCambio = :idSolicitudCambio")
    Optional<SolicitudCambio> findByIdWithLock(@Param("idSolicitudCambio") Long idSolicitudCambio);

    List<SolicitudCambio> findByEstadoSolicitud(EstadoSolicitud estadoSolicitud);

    List<SolicitudCambio> findByEstadoSolicitudAndTipoCambioInOrderByFechaRegistroAsc(
        EstadoSolicitud estadoSolicitud,
        Collection<TipoCambio> tiposCambio
    );

    List<SolicitudCambio> findByDeposito_IdDepositoOrderByFechaRegistroDesc(Long idDeposito);

    List<SolicitudCambio> findByBeneficiarioExpediente_IdRelacionOrderByFechaRegistroDesc(Long idRelacion);

    boolean existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
        Long idRelacion,
        TipoCambio tipoCambio,
        Collection<EstadoSolicitud> estados
    );
}
