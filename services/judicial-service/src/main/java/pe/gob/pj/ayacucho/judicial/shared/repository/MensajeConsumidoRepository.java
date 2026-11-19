package pe.gob.pj.ayacucho.judicial.shared.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.shared.domain.MensajeConsumido;
import pe.gob.pj.ayacucho.judicial.shared.domain.MensajeConsumidoId;

import java.time.Instant;
import java.util.UUID;

@Repository
public interface MensajeConsumidoRepository extends JpaRepository<MensajeConsumido, MensajeConsumidoId> {

    boolean existsById_ConsumidorIdAndId_IdEvento(String consumidorId, UUID idEvento);

    /**
     * Inserción atómica de deduplicación con ON CONFLICT DO NOTHING.
     * Retorna 1 si el evento fue insertado por primera vez para este consumidor,
     * o 0 si ya había sido consumido previamente (idempotencia garantizada).
     */
    @Modifying
    @Query(value = """
        INSERT INTO mensaje_consumido (consumidor_id, id_evento, tipo_evento, consumido_en)
        VALUES (:consumidorId, :idEvento, :tipoEvento, :consumidoEn)
        ON CONFLICT (consumidor_id, id_evento) DO NOTHING
        """, nativeQuery = true)
    int registrarConsumoSiNoExiste(@Param("consumidorId") String consumidorId,
                                   @Param("idEvento") UUID idEvento,
                                   @Param("tipoEvento") String tipoEvento,
                                   @Param("consumidoEn") Instant consumidoEn);
}
