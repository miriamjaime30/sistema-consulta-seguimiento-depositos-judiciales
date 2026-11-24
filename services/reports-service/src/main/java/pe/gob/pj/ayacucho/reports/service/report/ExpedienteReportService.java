package pe.gob.pj.ayacucho.reports.service.report;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteTimelineResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteVersionDto;
import pe.gob.pj.ayacucho.reports.exception.EventoNoEncontradoException;
import pe.gob.pj.ayacucho.reports.exception.HistorialNoDisponibleException;
import pe.gob.pj.ayacucho.reports.persistence.report.ReportReadOnlyRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Servicio de orquestación de consultas analíticas, timeline de versiones y diagnóstico.
 */
@Service
@Transactional(readOnly = true)
public class ExpedienteReportService {

    public static final int MAX_VERSIONES_FALTANTES_ENUMERADAS = 100;

    private final ReportReadOnlyRepository repository;

    public ExpedienteReportService(ReportReadOnlyRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository no puede ser nulo");
    }

    public ExpedienteTimelineResponseDto obtenerTimeline(Long expedienteId) {
        if (expedienteId == null || expedienteId <= 0) {
            throw new IllegalArgumentException("El expedienteId debe ser un número positivo mayor a cero");
        }

        List<ExpedienteVersionDto> versiones = repository.consultarTimelineExpediente(expedienteId);
        if (versiones.isEmpty()) {
            throw new HistorialNoDisponibleException(expedienteId);
        }

        String numeroExpediente = versiones.get(0).numeroExpediente();
        long primeraVersion = versiones.get(0).version();
        long ultimaVersion = versiones.get(versiones.size() - 1).version();
        long totalRegistradas = (long) versiones.size();

        // Análisis causal de integridad de versiones
        boolean origenPresente = (primeraVersion == 1L);
        boolean esHistorialCompleto = origenPresente && (totalRegistradas == ultimaVersion);

        List<Long> versionesFaltantes = new ArrayList<>();
        long totalFaltantes = 0L;
        boolean truncada = false;

        if (!esHistorialCompleto) {
            long versionEsperada = 1L;
            for (ExpedienteVersionDto v : versiones) {
                while (versionEsperada < v.version()) {
                    totalFaltantes++;
                    if (versionesFaltantes.size() < MAX_VERSIONES_FALTANTES_ENUMERADAS) {
                        versionesFaltantes.add(versionEsperada);
                    } else {
                        truncada = true;
                    }
                    versionEsperada++;
                }
                versionEsperada = v.version() + 1L;
            }
        }

        return new ExpedienteTimelineResponseDto(
                expedienteId,
                numeroExpediente,
                totalRegistradas,
                primeraVersion,
                ultimaVersion,
                esHistorialCompleto,
                versionesFaltantes,
                truncada,
                totalFaltantes,
                versiones
        );
    }

    public ExpedienteResumenResponseDto obtenerResumen(Long expedienteId) {
        if (expedienteId == null || expedienteId <= 0) {
            throw new IllegalArgumentException("El expedienteId debe ser un número positivo mayor a cero");
        }

        return repository.consultarResumenExpediente(expedienteId)
                .orElseThrow(() -> new HistorialNoDisponibleException(expedienteId));
    }

    public EventStatusResponseDto obtenerEstadoEvento(UUID eventId) {
        if (eventId == null) {
            throw new IllegalArgumentException("El eventId no puede ser nulo");
        }

        return repository.consultarEstadoEvento(eventId)
                .orElseThrow(() -> new EventoNoEncontradoException(eventId));
    }

    public AnomalyMetricsResponseDto obtenerMetricasAnomalias() {
        return repository.consultarMetricasAnomalias();
    }
}
