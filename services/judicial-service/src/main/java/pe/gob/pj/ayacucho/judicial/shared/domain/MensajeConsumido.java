package pe.gob.pj.ayacucho.judicial.shared.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Entidad JPA para la tabla 'mensaje_consumido'.
 * Registra deduplicación idempotente por cada consumidor lógico.
 */
@Entity
@Table(name = "mensaje_consumido")
public class MensajeConsumido {

    @EmbeddedId
    private MensajeConsumidoId id;

    @Column(name = "tipo_evento", nullable = false, length = 100)
    private String tipoEvento;

    @Column(name = "consumido_en", nullable = false, updatable = false)
    private Instant consumidoEn;

    public MensajeConsumido() {
    }

    public MensajeConsumido(String consumidorId, UUID idEvento, String tipoEvento) {
        this.id = new MensajeConsumidoId(consumidorId, idEvento);
        this.tipoEvento = tipoEvento;
        this.consumidoEn = Instant.now();
    }

    public MensajeConsumido(MensajeConsumidoId id, String tipoEvento, Instant consumidoEn) {
        this.id = id;
        this.tipoEvento = tipoEvento;
        this.consumidoEn = consumidoEn != null ? consumidoEn : Instant.now();
    }

    @PrePersist
    public void prePersist() {
        if (this.consumidoEn == null) {
            this.consumidoEn = Instant.now();
        }
    }

    public MensajeConsumidoId getId() {
        return id;
    }

    public void setId(MensajeConsumidoId id) {
        this.id = id;
    }

    public String getTipoEvento() {
        return tipoEvento;
    }

    public void setTipoEvento(String tipoEvento) {
        this.tipoEvento = tipoEvento;
    }

    public Instant getConsumidoEn() {
        return consumidoEn;
    }

    public void setConsumidoEn(Instant consumidoEn) {
        this.consumidoEn = consumidoEn;
    }

    public String getConsumidorId() {
        return id != null ? id.getConsumidorId() : null;
    }

    public UUID getIdEvento() {
        return id != null ? id.getIdEvento() : null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MensajeConsumido that = (MensajeConsumido) o;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}
