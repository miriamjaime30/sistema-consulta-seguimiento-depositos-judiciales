package pe.gob.pj.ayacucho.judicial.shared.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID>, OutboxEventRepositoryCustom {

    List<OutboxEvent> findByEstadoPublicacionOrderByCreadoEnAsc(EstadoPublicacion estado);

    long countByEstadoPublicacion(EstadoPublicacion estado);

    /**
     * Asentamiento exitoso condicionado por fencing token.
     * Requiere id_evento, token_lease y estado EN_PROCESO.
     * Retorna 1 si se asentó exitosamente, o 0 si hubo conflicto de fencing (lease revocado/expirado).
     */
    @Modifying
    @Query(value = """
        UPDATE outbox_event
        SET estado_publicacion = 'PUBLICADO',
            token_lease = NULL,
            reservado_por = NULL,
            bloqueado_hasta = NULL,
            proximo_intento_en = NULL,
            publicado_en = :publicadoEn
        WHERE id_evento = :idEvento
          AND token_lease = :tokenLease
          AND estado_publicacion = 'EN_PROCESO'
        """, nativeQuery = true)
    int asentarPublicacionExitosa(@Param("idEvento") UUID idEvento,
                                  @Param("tokenLease") UUID tokenLease,
                                  @Param("publicadoEn") Instant publicadoEn);

    /**
     * Registro de reintento fallido condicionado por fencing token (cuando no se ha alcanzado max_reintentos).
     * Incrementa atómicamente reintentos en 1, limpia el lease, asigna proximo_intento_en con Full Jitter
     * y retorna el evento a PENDIENTE.
     * Retorna 1 si tuvo éxito, 0 si el lease ya no pertenecía al worker (zombie).
     */
    @Modifying
    @Query(value = """
        UPDATE outbox_event
        SET estado_publicacion = 'PENDIENTE',
            reintentos = reintentos + 1,
            token_lease = NULL,
            reservado_por = NULL,
            bloqueado_hasta = NULL,
            proximo_intento_en = :proximoIntento,
            ultimo_error = :ultimoError
        WHERE id_evento = :idEvento
          AND token_lease = :tokenLease
          AND estado_publicacion = 'EN_PROCESO'
          AND reintentos + 1 < max_reintentos
        """, nativeQuery = true)
    int registrarReintentoFallido(@Param("idEvento") UUID idEvento,
                                  @Param("tokenLease") UUID tokenLease,
                                  @Param("proximoIntento") Instant proximoIntento,
                                  @Param("ultimoError") String ultimoError);

    /**
     * Registro de fallo terminal condicionado por fencing token (cuando reintentos + 1 >= max_reintentos).
     * Pasa a estado FALLIDO, incrementa reintentos a max_reintentos, limpia lease y almacena el error final.
     * Retorna 1 si tuvo éxito, 0 si el lease ya no pertenecía al worker.
     */
    @Modifying
    @Query(value = """
        UPDATE outbox_event
        SET estado_publicacion = 'FALLIDO',
            reintentos = reintentos + 1,
            token_lease = NULL,
            reservado_por = NULL,
            bloqueado_hasta = NULL,
            proximo_intento_en = NULL,
            ultimo_error = :ultimoError
        WHERE id_evento = :idEvento
          AND token_lease = :tokenLease
          AND estado_publicacion = 'EN_PROCESO'
          AND reintentos + 1 >= max_reintentos
        """, nativeQuery = true)
    int registrarFalloTerminal(@Param("idEvento") UUID idEvento,
                               @Param("tokenLease") UUID tokenLease,
                               @Param("ultimoError") String ultimoError);

    /**
     * Sweeper: Recuperación de eventos cuyo lease expiró (bloqueado_hasta < ahora),
     * retornándolos a PENDIENTE con un nuevo proximo_intento_en si aún tienen intentos disponibles.
     * Incrementa reintentos en 1 y revoca el token anterior.
     */
    @Modifying
    @Query(value = """
        UPDATE outbox_event
        SET estado_publicacion = 'PENDIENTE',
            reintentos = reintentos + 1,
            token_lease = NULL,
            reservado_por = NULL,
            bloqueado_hasta = NULL,
            proximo_intento_en = :proximoIntento,
            ultimo_error = :errorMsg
        WHERE estado_publicacion = 'EN_PROCESO'
          AND bloqueado_hasta < :ahora
          AND reintentos + 1 < max_reintentos
        """, nativeQuery = true)
    int recuperarLeasesExpiradosAPendiente(@Param("ahora") Instant ahora,
                                          @Param("proximoIntento") Instant proximoIntento,
                                          @Param("errorMsg") String errorMsg);

    /**
     * Sweeper: Transición a FALLIDO de eventos cuyo lease expiró y ya agotaron sus reintentos máximos.
     */
    @Modifying
    @Query(value = """
        UPDATE outbox_event
        SET estado_publicacion = 'FALLIDO',
            reintentos = reintentos + 1,
            token_lease = NULL,
            reservado_por = NULL,
            bloqueado_hasta = NULL,
            proximo_intento_en = NULL,
            ultimo_error = :errorMsg
        WHERE estado_publicacion = 'EN_PROCESO'
          AND bloqueado_hasta < :ahora
          AND reintentos + 1 >= max_reintentos
        """, nativeQuery = true)
    int recuperarLeasesExpiradosAFallido(@Param("ahora") Instant ahora,
                                        @Param("errorMsg") String errorMsg);
}
