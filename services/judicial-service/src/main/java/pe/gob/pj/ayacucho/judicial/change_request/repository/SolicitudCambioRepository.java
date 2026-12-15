package pe.gob.pj.ayacucho.judicial.change_request.repository;

import jakarta.persistence.LockModeType;
import pe.gob.pj.ayacucho.judicial.change_request.domain.EstadoSolicitud;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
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
     *
     * <p>TASK-77K: {@code SolicitudCambioResponse.from} expone {@code numeroDeposito} y {@code numeroExpediente}
     * (TASK-77G), que inicializaban los proxies LAZY con un SELECT adicional por depósito y por expediente
     * distintos de la página (N+1). El grafo carga ambas relaciones ManyToOne en la misma consulta paginada mediante
     * LEFT JOIN: no multiplica filas, la paginación se mantiene en SQL, conserva las solicitudes sin depósito (ALTA)
     * o sin expediente, y la consulta COUNT derivada no cambia.
     */
    @EntityGraph(attributePaths = {"deposito", "expediente"})
    Page<SolicitudCambio> findByEstadoSolicitudAndTipoCambioIn(
        EstadoSolicitud estadoSolicitud,
        Collection<TipoCambio> tipoCambio,
        Pageable pageable
    );

    /** TASK-77K: mismo grafo que la bandeja paginada; el historial también se mapea con {@code SolicitudCambioResponse.from}. */
    @EntityGraph(attributePaths = {"deposito", "expediente"})
    List<SolicitudCambio> findByDeposito_IdDepositoOrderByFechaRegistroDesc(Long idDeposito);

    /** TASK-77K: mismo grafo que la bandeja paginada; el historial también se mapea con {@code SolicitudCambioResponse.from}. */
    @EntityGraph(attributePaths = {"deposito", "expediente"})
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

    /**
     * TASK-UX-03 (E): bloqueo transaccional (advisory lock de PostgreSQL) por número de depósito.
     *
     * <p>El número propuesto de una solicitud ALTA_DEPOSITO vive dentro de {@code datos_propuestos} (JSONB) y no
     * tiene índice único: sin este bloqueo, dos registros simultáneos con el mismo número podrían pasar ambos la
     * comprobación previa. El bloqueo se libera solo al terminar la transacción (commit o rollback), de modo que
     * el segundo registro espera y, al continuar, su consulta ve la solicitud ya confirmada del primero.
     * Requiere PostgreSQL 11+ ({@code hashtextextended}).
     */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:clave, 0)) AS text)", nativeQuery = true)
    String bloquearClaveTransaccional(@Param("clave") String clave);

    /**
     * TASK-UX-03 (E): indica si existe una solicitud ALTA_DEPOSITO abierta (PENDIENTE u OBSERVADA) con el número de
     * depósito indicado, comparado de forma exacta como lo hace la restricción única de {@code deposito_judicial}.
     */
    @Query(value = """
        SELECT EXISTS (
            SELECT 1 FROM public.solicitud_cambio s
            WHERE s.tipo_cambio = 'ALTA_DEPOSITO'
              AND s.estado_solicitud IN ('PENDIENTE', 'OBSERVADA')
              AND upper(s.datos_propuestos ->> 'numeroDeposito') = upper(:numeroDeposito)
        )
        """, nativeQuery = true)
    boolean existeAltaDepositoAbiertaConNumero(@Param("numeroDeposito") String numeroDeposito);
}
