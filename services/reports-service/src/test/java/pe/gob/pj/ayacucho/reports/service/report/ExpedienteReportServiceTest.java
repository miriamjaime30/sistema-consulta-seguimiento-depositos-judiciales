package pe.gob.pj.ayacucho.reports.service.report;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteTimelineResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteVersionDto;
import pe.gob.pj.ayacucho.reports.exception.EventoNoEncontradoException;
import pe.gob.pj.ayacucho.reports.exception.HistorialNoDisponibleException;
import pe.gob.pj.ayacucho.reports.persistence.report.ReportReadOnlyRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias de ExpedienteReportService")
class ExpedienteReportServiceTest {

    @Mock
    private ReportReadOnlyRepository repository;

    private ExpedienteReportService service;

    @BeforeEach
    void setUp() {
        service = new ExpedienteReportService(repository);
    }

    private ExpedienteVersionDto createVersion(long version, String estado) {
        return new ExpedienteVersionDto(
                version,
                "00123-2026-0-0501-JR-CI-01",
                "AYACUCHO",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "1",
                estado,
                "OBLIGACION DE DAR SUMA DE DINERO",
                Instant.parse("2026-11-20T10:00:00Z"),
                Instant.parse("2026-11-20T10:00:00Z"),
                "PROCESADO"
        );
    }

    @Test
    @DisplayName("Timeline completo: versiones 1, 2, 3 consecutivas")
    void timelineCompletoConsecutivo() {
        long expedienteId = 100L;
        List<ExpedienteVersionDto> versions = List.of(
                createVersion(1L, "TRAMITE"),
                createVersion(2L, "AUDIENCIA"),
                createVersion(3L, "SENTENCIA")
        );
        when(repository.consultarTimelineExpediente(expedienteId)).thenReturn(versions);

        ExpedienteTimelineResponseDto dto = service.obtenerTimeline(expedienteId);

        assertThat(dto.expedienteId()).isEqualTo(expedienteId);
        assertThat(dto.totalVersionesRegistradas()).isEqualTo(3L);
        assertThat(dto.primeraVersionRegistrada()).isEqualTo(1L);
        assertThat(dto.ultimaVersionRegistrada()).isEqualTo(3L);
        assertThat(dto.historialCompleto()).isTrue();
        assertThat(dto.versionesFaltantes()).isEmpty();
        assertThat(dto.versionesFaltantesTruncadas()).isFalse();
        assertThat(dto.totalVersionesFaltantes()).isEqualTo(0L);
        assertThat(dto.versiones()).hasSize(3);
    }

    @Test
    @DisplayName("Timeline incompleto por origen ausente: inicia en versión 2")
    void timelineIncompletoOrigenAusente() {
        long expedienteId = 101L;
        List<ExpedienteVersionDto> versions = List.of(
                createVersion(2L, "AUDIENCIA"),
                createVersion(3L, "SENTENCIA")
        );
        when(repository.consultarTimelineExpediente(expedienteId)).thenReturn(versions);

        ExpedienteTimelineResponseDto dto = service.obtenerTimeline(expedienteId);

        assertThat(dto.historialCompleto()).isFalse();
        assertThat(dto.primeraVersionRegistrada()).isEqualTo(2L);
        assertThat(dto.versionesFaltantes()).containsExactly(1L);
        assertThat(dto.totalVersionesFaltantes()).isEqualTo(1L);
        assertThat(dto.versionesFaltantesTruncadas()).isFalse();
    }

    @Test
    @DisplayName("Timeline incompleto por gaps intermedios: versiones 1 y 4 registradas")
    void timelineIncompletoConGapsIntermedios() {
        long expedienteId = 102L;
        List<ExpedienteVersionDto> versions = List.of(
                createVersion(1L, "TRAMITE"),
                createVersion(4L, "SENTENCIA")
        );
        when(repository.consultarTimelineExpediente(expedienteId)).thenReturn(versions);

        ExpedienteTimelineResponseDto dto = service.obtenerTimeline(expedienteId);

        assertThat(dto.historialCompleto()).isFalse();
        assertThat(dto.versionesFaltantes()).containsExactly(2L, 3L);
        assertThat(dto.totalVersionesFaltantes()).isEqualTo(2L);
        assertThat(dto.versionesFaltantesTruncadas()).isFalse();
    }

    @Test
    @DisplayName("Timeline con salto causal masivo trunca la lista a 100 elementos")
    void timelineSaltoCausalMasivoTruncado() {
        long expedienteId = 103L;
        // Salto de versión 1 a 200 (faltan 198 versiones)
        List<ExpedienteVersionDto> versions = List.of(
                createVersion(1L, "TRAMITE"),
                createVersion(200L, "SENTENCIA")
        );
        when(repository.consultarTimelineExpediente(expedienteId)).thenReturn(versions);

        ExpedienteTimelineResponseDto dto = service.obtenerTimeline(expedienteId);

        assertThat(dto.historialCompleto()).isFalse();
        assertThat(dto.totalVersionesFaltantes()).isEqualTo(198L);
        assertThat(dto.versionesFaltantesTruncadas()).isTrue();
        assertThat(dto.versionesFaltantes()).hasSize(100);
        assertThat(dto.versionesFaltantes().get(0)).isEqualTo(2L);
        assertThat(dto.versionesFaltantes().get(99)).isEqualTo(101L);
    }

    @Test
    @DisplayName("Expediente sin eventos lanza HistorialNoDisponibleException")
    void timelineSinEventosLanzaHistorialNoDisponibleException() {
        long expedienteId = 999L;
        when(repository.consultarTimelineExpediente(expedienteId)).thenReturn(List.of());

        assertThatThrownBy(() -> service.obtenerTimeline(expedienteId))
                .isInstanceOf(HistorialNoDisponibleException.class)
                .hasMessageContaining("No se encontró historial disponible para el expediente con ID 999");
    }

    @Test
    @DisplayName("Parámetro expedienteId nulo o menor igual a cero lanza IllegalArgumentException")
    void parametrosInvalidosLanzanIllegalArgumentException() {
        assertThatThrownBy(() -> service.obtenerTimeline(null))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.obtenerTimeline(0L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.obtenerTimeline(-5L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.obtenerResumen(0L))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.obtenerEstadoEvento(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Resumen retorna estado consolidado correctamente")
    void resumenRetornaEstadoConsolidado() {
        long expedienteId = 105L;
        ExpedienteResumenResponseDto resumenDto = new ExpedienteResumenResponseDto(
                expedienteId,
                "00123-2026-0-0501-JR-CI-01",
                "AYACUCHO",
                "JUZGADO_ESPECIALIZADO",
                "CIVIL",
                "1",
                "EN_EJECUCION",
                "OBLIGACION DE DAR SUMA DE DINERO",
                Instant.parse("2026-11-20T10:00:00Z"),
                Instant.parse("2026-11-23T11:45:00Z"),
                3L,
                3L,
                1L,
                true,
                false
        );
        when(repository.consultarResumenExpediente(expedienteId)).thenReturn(Optional.of(resumenDto));

        ExpedienteResumenResponseDto result = service.obtenerResumen(expedienteId);

        assertThat(result.expedienteId()).isEqualTo(expedienteId);
        assertThat(result.estadoActual()).isEqualTo("EN_EJECUCION");
        assertThat(result.esHistorialCompleto()).isTrue();
        assertThat(result.tieneAnomalias()).isFalse();
    }

    @Test
    @DisplayName("Resumen de expediente sin registros lanza HistorialNoDisponibleException")
    void resumenSinRegistrosLanzaHistorialNoDisponibleException() {
        long expedienteId = 999L;
        when(repository.consultarResumenExpediente(expedienteId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.obtenerResumen(expedienteId))
                .isInstanceOf(HistorialNoDisponibleException.class)
                .hasMessageContaining("No se encontró historial disponible para el expediente con ID 999");
    }

    @Test
    @DisplayName("Estado de evento existente retorna DTO operacional")
    void estadoEventoExistenteRetornaDto() {
        UUID eventId = UUID.randomUUID();
        EventStatusResponseDto statusDto = new EventStatusResponseDto(
                eventId,
                "PROCESADO",
                "expediente",
                "105",
                3L,
                Instant.now(),
                Instant.now(),
                1,
                false,
                null,
                null
        );
        when(repository.consultarEstadoEvento(eventId)).thenReturn(Optional.of(statusDto));

        EventStatusResponseDto result = service.obtenerEstadoEvento(eventId);

        assertThat(result.eventId()).isEqualTo(eventId);
        assertThat(result.estadoInbox()).isEqualTo("PROCESADO");
        assertThat(result.poseeAnomalia()).isFalse();
    }

    @Test
    @DisplayName("Estado de evento no existente lanza EventoNoEncontradoException")
    void estadoEventoInexistenteLanzaEventoNoEncontradoException() {
        UUID eventId = UUID.randomUUID();
        when(repository.consultarEstadoEvento(eventId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.obtenerEstadoEvento(eventId))
                .isInstanceOf(EventoNoEncontradoException.class)
                .hasMessageContaining("No se encontró información operacional para el evento");
    }

    @Test
    @DisplayName("Métricas de anomalías delega a repositorio y retorna conteos agregados")
    void metricasAnomaliasRetornaConteos() {
        AnomalyMetricsResponseDto metricsDto = new AnomalyMetricsResponseDto(
                10L, 2L, 1L, 6L, 1L, 1L, 3L, 4L, 2L
        );
        when(repository.consultarMetricasAnomalias()).thenReturn(metricsDto);

        AnomalyMetricsResponseDto result = service.obtenerMetricasAnomalias();

        assertThat(result.totalAnomalias()).isEqualTo(10L);
        assertThat(result.anomaliasAbiertas()).isEqualTo(2L);
        assertThat(result.anomaliasCriticas()).isEqualTo(1L);
    }
}
