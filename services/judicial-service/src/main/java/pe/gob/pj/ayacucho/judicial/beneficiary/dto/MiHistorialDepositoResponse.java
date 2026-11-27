package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;

import java.time.Instant;

/**
 * Registro cronológico público-beneficiario de transiciones de estado de un depósito propio.
 * Omite explícitamente identificadores de personal judicial, IDs de solicitudes internas y
 * observaciones operativas del trámite cuatro ojos.
 */
public record MiHistorialDepositoResponse(
        Long idHistorial,
        String estadoAnterior,
        String estadoNuevo,
        Instant fechaCambio
) {
    public static MiHistorialDepositoResponse from(HistorialDeposito historial) {
        return new MiHistorialDepositoResponse(
                historial.getIdHistorial(),
                historial.getEstadoAnterior(),
                historial.getEstadoNuevo(),
                historial.getFechaCambio()
        );
    }
}
