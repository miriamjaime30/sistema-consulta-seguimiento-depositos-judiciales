package pe.gob.pj.ayacucho.judicial.consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.shared.event.JudicialEventEnvelope;
import pe.gob.pj.ayacucho.judicial.shared.repository.MensajeConsumidoRepository;

import java.time.Instant;
import java.util.UUID;

/**
 * Servicio transaccional de deduplicación y ejecución de efecto para consumidores de eventos.
 * Garantiza atomicidad local: el registro de deduplicación en 'mensaje_consumido' y el efecto
 * de negocio ocurren dentro de la misma transacción física.
 */
@Service
public class IdempotentConsumerService {

    private static final Logger log = LoggerFactory.getLogger(IdempotentConsumerService.class);

    private final MensajeConsumidoRepository mensajeConsumidoRepository;

    public IdempotentConsumerService(MensajeConsumidoRepository mensajeConsumidoRepository) {
        this.mensajeConsumidoRepository = mensajeConsumidoRepository;
    }

    /**
     * Procesa un evento de manera idempotente.
     * Si el evento no ha sido consumido por este consumidorId, inserta el registro y ejecuta el efecto.
     * Si ya fue consumido, omite el efecto de negocio de manera segura.
     *
     * @return true si fue procesado por primera vez; false si fue detectado como duplicado y omitido.
     */
    @Transactional
    public boolean procesarEventoTransaccional(JudicialEventEnvelope envelope,
                                              String consumidorId,
                                              Runnable efectoNegocio) {
        UUID idEvento = envelope.getEventId();
        String tipoEvento = envelope.getEventType();

        // Inserción atómica con ON CONFLICT DO NOTHING
        int filas = mensajeConsumidoRepository.registrarConsumoSiNoExiste(
                consumidorId,
                idEvento,
                tipoEvento,
                Instant.now()
        );

        if (filas == 1) {
            // Primer consumo legítimo: ejecutar efecto de negocio
            if (efectoNegocio != null) {
                efectoNegocio.run();
            }
            log.info("Evento procesado exitosamente por consumidor '{}': id={}, tipo={}",
                    consumidorId, idEvento, tipoEvento);
            return true;
        } else {
            // Evento duplicado: omitir efecto
            log.info("Evento duplicado omitido por consumidor '{}' (ya registrado en mensaje_consumido): id={}",
                    consumidorId, idEvento);
            return false;
        }
    }
}
