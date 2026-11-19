package pe.gob.pj.ayacucho.judicial.shared.repository;

import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;

import java.time.Instant;
import java.util.List;

public interface OutboxEventRepositoryCustom {

    /**
     * Reclama atómicamente un lote de eventos en estado PENDIENTE usando FOR UPDATE SKIP LOCKED
     * y genera un token_lease impredecible (gen_random_uuid()) por cada evento reservado.
     * Los eventos pasan inmediatamente a EN_PROCESO con bloqueado_hasta y reservado_por asignados,
     * y proximo_intento_en = NULL, cumpliendo las invariantes de PostgreSQL.
     */
    List<OutboxEvent> reclamarEventosParaPublicacion(int limite, Instant ahora, Instant bloqueadoHasta, String reservadoPor);
}
