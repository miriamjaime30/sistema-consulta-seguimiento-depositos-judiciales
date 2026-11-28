package pe.gob.pj.ayacucho.judicial.change_request.repository;

import jakarta.persistence.LockModeType;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.Pageable;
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

    @Query("SELECT s.deposito.idDeposito FROM SolicitudCambio s WHERE s.idSolicitudCambio = :idSolicitudCambio")
    Optional<Long> findIdDepositoByIdSolicitudCambio(@Param("idSolicitudCambio") Long idSolicitudCambio);

    List<SolicitudCambio> findByEstadoSolicitud(EstadoSolicitud estadoSolicitud);

    List<SolicitudCambio> findByEstadoSolicitudAndTipoCambioInOrderByFechaRegistroAsc(
        EstadoSolicitud estadoSolicitud,
        Collection<TipoCambio> tiposCambio
    );

    /**
     * Consulta paginada de solicitudes pendientes filtradas por tipo de cambio.
     * El orden determinista (FIFO por fechaRegistro ASC, idSolicitudCambio ASC) se
     * controla a través del {@link Pageable} que se construye con un {@code Sort} explícito.
     *
     * @param estadoSolicitud estado a filtrar (normalmente {@code PENDIENTE}).
     * @param tipoCambio      colección de tipos autorizados para el actor.
     * @param pageable        parámetros de paginación y ordenamiento.
     * @return página de solicitudes que cumple el filtro.
     */
    Page<SolicitudCambio> findByEstadoSolicitudAndTipoCambioIn(
        EstadoSolicitud estadoSolicitud,
        Collection<TipoCambio> tipoCambio,
        Pageable pageable
    );

    List<SolicitudCambio> findByDeposito_IdDepositoOrderByFechaRegistroDesc(Long idDeposito);

    List<SolicitudCambio> findByBeneficiarioExpediente_IdRelacionOrderByFechaRegistroDesc(Long idRelacion);

    boolean existsByBeneficiarioExpediente_IdRelacionAndTipoCambioAndEstadoSolicitudIn(
        Long idRelacion,
        TipoCambio tipoCambio,
        Collection<EstadoSolicitud> estados
    );

    boolean existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
        Long idDeposito,
        Collection<TipoCambio> tiposCambio,
        Collection<EstadoSolicitud> estados
    );

    @Query("""
        SELECT s FROM SolicitudCambio s
        WHERE s.deposito.idDeposito IN :depositoIds
          AND s.estadoSolicitud = :estado
          AND s.tipoCambio IN :tipos
        ORDER BY s.fechaValidacion DESC, s.idSolicitudCambio DESC
    """)
    List<SolicitudCambio> findByDepositoIdsAndEstadoAndTiposOrderByValidacionDesc(
        @Param("depositoIds") Collection<Long> depositoIds,
        @Param("estado") EstadoSolicitud estado,
        @Param("tipos") Collection<TipoCambio> tipos
    );

    @Query("""
        SELECT s FROM SolicitudCambio s
        WHERE s.deposito.idDeposito IN :depositoIds
          AND s.estadoSolicitud = :estado
          AND s.tipoCambio IN :tipos
        ORDER BY s.fechaValidacion DESC, s.idSolicitudCambio DESC
    """)
    List<SolicitudCambio> findReporteEvidenciasAprobadasPaginadas(
        @Param("depositoIds") Collection<Long> depositoIds,
        @Param("estado") EstadoSolicitud estado,
        @Param("tipos") Collection<TipoCambio> tipos,
        Pageable pageable
    );
}
