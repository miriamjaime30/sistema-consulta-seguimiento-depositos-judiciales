package pe.gob.pj.ayacucho.judicial.shared.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;

import java.time.Instant;
import java.util.List;

@Repository
public class OutboxEventRepositoryImpl implements OutboxEventRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @SuppressWarnings("unchecked")
    public List<OutboxEvent> reclamarEventosParaPublicacion(int limite, Instant ahora,
                                                            Instant bloqueadoHasta, String reservadoPor) {
        String sql = """
            WITH elegibles AS (
                SELECT id_evento
                FROM outbox_event
                WHERE estado_publicacion = 'PENDIENTE'
                  AND proximo_intento_en <= :ahora
                ORDER BY proximo_intento_en ASC, creado_en ASC
                LIMIT :limite
                FOR UPDATE SKIP LOCKED
            )
            UPDATE outbox_event o
            SET estado_publicacion = 'EN_PROCESO',
                proximo_intento_en = NULL,
                bloqueado_hasta = :bloqueadoHasta,
                token_lease = gen_random_uuid(),
                reservado_por = :reservadoPor
            FROM elegibles
            WHERE o.id_evento = elegibles.id_evento
            RETURNING o.*
            """;

        return entityManager.createNativeQuery(sql, OutboxEvent.class)
            .setParameter("ahora", ahora)
            .setParameter("limite", limite)
            .setParameter("bloqueadoHasta", bloqueadoHasta)
            .setParameter("reservadoPor", reservadoPor)
            .getResultList();
    }
}
