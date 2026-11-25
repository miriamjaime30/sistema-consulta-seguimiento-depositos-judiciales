package pe.gob.pj.ayacucho.judicial.domain;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.EstadoAsociacion;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BeneficiarioExpedienteDomainTest {

    @Test
    @DisplayName("Debe autorizar consulta cuando la asociación está activa, autorizada y en rango de fechas vigente")
    void debeAutorizarConsultaVigente() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(5, ChronoUnit.DAYS))
            .fechaFin(ahora.plus(30, ChronoUnit.DAYS))
            .build();

        assertTrue(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("No debe autorizar consulta si la asociación no tiene la bandera autorizado=true")
    void noDebeAutorizarSinBanderaAutorizado() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(false)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(5, ChronoUnit.DAYS))
            .build();

        assertFalse(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("No debe autorizar consulta si el estado de la asociación es INACTIVO o REVOCADO")
    void noDebeAutorizarSiEstadoNoEsActivo() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asocInactiva = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.INACTIVO)
            .fechaInicio(ahora.minus(5, ChronoUnit.DAYS))
            .build();

        BeneficiarioExpediente asocRevocada = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.REVOCADO)
            .fechaInicio(ahora.minus(5, ChronoUnit.DAYS))
            .build();

        assertFalse(asocInactiva.isVigenteParaConsulta(ahora));
        assertFalse(asocRevocada.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("No debe autorizar consulta si la fecha fin de vigencia ya venció (asociación expirada)")
    void noDebeAutorizarSiFechaFinVencio() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(30, ChronoUnit.DAYS))
            .fechaFin(ahora.minus(1, ChronoUnit.DAYS))
            .build();

        assertFalse(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("No debe autorizar consulta si la fecha de inicio es futura")
    void noDebeAutorizarSiFechaInicioFutura() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.plus(5, ChronoUnit.DAYS))
            .build();

        assertFalse(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("No debe autorizar consulta en el límite exacto de expiración (ahora == fechaFin)")
    void noDebeAutorizarEnLimiteExactoDeExpiracion() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(10, ChronoUnit.DAYS))
            .fechaFin(ahora) // El instante exacto de corte
            .build();

        // fechaFin.isAfter(ahora) es false cuando fechaFin == ahora (el rango es [inicio, fin) exclusivo al cierre)
        assertFalse(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("Debe permitir desvinculación histórica y creación de una nueva asociación posterior válida")
    void debePermitirDesvinculacionYNuevaAsociacionPosterior() {
        Instant t0 = Instant.now().minus(60, ChronoUnit.DAYS);
        Instant t1 = Instant.now().minus(30, ChronoUnit.DAYS);
        Instant t2 = Instant.now();

        // 1. Primera asociación activa en el pasado
        BeneficiarioExpediente asoc1 = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(t0)
            .build();

        assertTrue(asoc1.isVigenteParaConsulta(t0.plus(5, ChronoUnit.DAYS)));

        // 2. Finalización / Desvinculación de la primera asociación
        asoc1.desvincular("Conclusión de patrocinio legal anterior", t1);
        assertEquals(EstadoAsociacion.INACTIVO, asoc1.getEstadoAsociacion());
        assertFalse(asoc1.isAutorizado());
        assertEquals(t1, asoc1.getFechaFin());
        assertFalse(asoc1.isVigenteParaConsulta(t2));

        // 3. Nueva asociación posterior para el mismo beneficiario y expediente
        BeneficiarioExpediente asoc2 = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(t2.minus(1, ChronoUnit.DAYS))
            .fechaFin(t2.plus(90, ChronoUnit.DAYS))
            .build();

        assertTrue(asoc2.isVigenteParaConsulta(t2));
    }

    @Test
    @DisplayName("Debe registrar la revocación inmediata de la autorización procesal")
    void debeRegistrarRevocacionInmediata() {
        Instant ahora = Instant.now();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(10, ChronoUnit.DAYS))
            .build();

        assertTrue(asoc.isVigenteParaConsulta(ahora.minus(1, ChronoUnit.DAYS)));

        asoc.revocar("Resolución Judicial N° 04 - Revocatoria de Poder", ahora);
        assertEquals(EstadoAsociacion.REVOCADO, asoc.getEstadoAsociacion());
        assertFalse(asoc.isAutorizado());
        assertEquals("Resolución Judicial N° 04 - Revocatoria de Poder", asoc.getMotivoDesvinculacion());
        assertFalse(asoc.isVigenteParaConsulta(ahora));
    }

    @Test
    @DisplayName("Debe registrar trazabilidad cuatro ojos al revocar e impedir doble revocación en dominio")
    void debeRegistrarTrazabilidadYRechazarDobleRevocacionEnDominio() {
        Instant ahora = Instant.now();
        UUID registrador = UUID.randomUUID();
        UUID revocador = UUID.randomUUID();
        BeneficiarioExpediente asoc = BeneficiarioExpediente.builder()
            .autorizado(true)
            .estadoAsociacion(EstadoAsociacion.ACTIVO)
            .fechaInicio(ahora.minus(5, ChronoUnit.DAYS))
            .idUsuarioRegistra(registrador)
            .build();

        asoc.revocar("Resolución 123", ahora, revocador, 42L);
        assertEquals(EstadoAsociacion.REVOCADO, asoc.getEstadoAsociacion());
        assertEquals(registrador, asoc.getIdUsuarioRegistra());
        assertEquals(revocador, asoc.getIdUsuarioRevoca());
        assertEquals(42L, asoc.getIdSolicitudRevocacion());
        assertFalse(asoc.isAutorizado());

        assertThrows(IllegalStateException.class, () ->
            asoc.revocar("Segunda revocación", ahora.plusSeconds(10), UUID.randomUUID(), 43L)
        );
    }
}
