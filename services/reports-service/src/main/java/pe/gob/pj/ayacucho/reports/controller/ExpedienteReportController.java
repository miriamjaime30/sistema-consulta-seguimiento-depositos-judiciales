package pe.gob.pj.ayacucho.reports.controller;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.reports.dto.AnomalyMetricsResponseDto;
import pe.gob.pj.ayacucho.reports.dto.EventStatusResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteResumenResponseDto;
import pe.gob.pj.ayacucho.reports.dto.ExpedienteTimelineResponseDto;
import pe.gob.pj.ayacucho.reports.service.report.ExpedienteReportService;

import java.util.Objects;
import java.util.UUID;

/**
 * Controlador REST para consultas de trazabilidad de expedientes y diagnóstico operacional.
 * Cumple con el contrato RBAC estricto derivado de identity-service.
 */
@RestController
@RequestMapping("/api/v1/reports")
@Validated
public class ExpedienteReportController {

    private final ExpedienteReportService reportService;

    public ExpedienteReportController(ExpedienteReportService reportService) {
        this.reportService = Objects.requireNonNull(reportService, "reportService no puede ser nulo");
    }

    /**
     * Consulta el historial causal ordenado de versiones del expediente judicial.
     * Roles autorizados: PERSONAL_JUDICIAL, PERSONAL_VALIDADOR (Permiso: REPORTE_CONSULTAR).
     * ADMINISTRADOR recibe 403 Forbidden.
     */
    @GetMapping("/expedientes/{expedienteId}/timeline")
    @PreAuthorize("hasAuthority('REPORTE_CONSULTAR')")
    public ResponseEntity<ExpedienteTimelineResponseDto> getTimeline(
            @PathVariable("expedienteId") @NotNull @Min(1) Long expedienteId
    ) {
        ExpedienteTimelineResponseDto timeline = reportService.obtenerTimeline(expedienteId);
        return ResponseEntity.ok(timeline);
    }

    /**
     * Consulta el estado más reciente y los indicadores de integridad causal del expediente.
     * Roles autorizados: PERSONAL_JUDICIAL, PERSONAL_VALIDADOR (Permiso: REPORTE_CONSULTAR).
     * ADMINISTRADOR recibe 403 Forbidden.
     */
    @GetMapping("/expedientes/{expedienteId}/resumen")
    @PreAuthorize("hasAuthority('REPORTE_CONSULTAR')")
    public ResponseEntity<ExpedienteResumenResponseDto> getResumen(
            @PathVariable("expedienteId") @NotNull @Min(1) Long expedienteId
    ) {
        ExpedienteResumenResponseDto resumen = reportService.obtenerResumen(expedienteId);
        return ResponseEntity.ok(resumen);
    }

    /**
     * Consulta el estado operacional de ingestión de un evento AMQP mediante su eventId.
     * Rol autorizado: ADMINISTRADOR (vía claim roles: ["ADMINISTRADOR"]).
     * Personal jurisdiccional recibe 403 Forbidden.
     */
    @GetMapping("/events/{eventId}/status")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<EventStatusResponseDto> getEventStatus(
            @PathVariable("eventId") @NotNull UUID eventId
    ) {
        EventStatusResponseDto status = reportService.obtenerEstadoEvento(eventId);
        return ResponseEntity.ok(status);
    }

    /**
     * Consulta métricas cuantitativas agregadas de anomalías para diagnóstico y soporte técnico.
     * Rol autorizado: ADMINISTRADOR (vía claim roles: ["ADMINISTRADOR"]).
     * Personal jurisdiccional recibe 403 Forbidden.
     */
    @GetMapping("/anomalies/metrics")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<AnomalyMetricsResponseDto> getAnomalyMetrics() {
        AnomalyMetricsResponseDto metrics = reportService.obtenerMetricasAnomalias();
        return ResponseEntity.ok(metrics);
    }
}
