package pe.gob.pj.ayacucho.judicial.shared.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Clave primaria compuesta para la tabla 'mensaje_consumido'.
 * Permite que múltiples consumidores lógicos procesen el mismo evento de manera independiente.
 */
@Embeddable
public class MensajeConsumidoId implements Serializable {

    @Column(name = "consumidor_id", nullable = false, length = 100)
    private String consumidorId;

    @Column(name = "id_evento", nullable = false)
    private UUID idEvento;

    public MensajeConsumidoId() {
    }

    public MensajeConsumidoId(String consumidorId, UUID idEvento) {
        this.consumidorId = consumidorId;
        this.idEvento = idEvento;
    }

    public String getConsumidorId() {
        return consumidorId;
    }

    public void setConsumidorId(String consumidorId) {
        this.consumidorId = consumidorId;
    }

    public UUID getIdEvento() {
        return idEvento;
    }

    public void setIdEvento(UUID idEvento) {
        this.idEvento = idEvento;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MensajeConsumidoId that = (MensajeConsumidoId) o;
        return Objects.equals(consumidorId, that.consumidorId) &&
               Objects.equals(idEvento, that.idEvento);
    }

    @Override
    public int hashCode() {
        return Objects.hash(consumidorId, idEvento);
    }
}
