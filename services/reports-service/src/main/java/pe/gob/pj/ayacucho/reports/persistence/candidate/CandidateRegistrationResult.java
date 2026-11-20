package pe.gob.pj.ayacucho.reports.persistence.candidate;

/**
 * Resultado del registro de un evento candidato para ordenamiento causal.
 */
public record CandidateRegistrationResult(
        String resultado,
        Long idCandidato
) {
    public boolean isRegistrado() {
        return "REGISTRADO".equalsIgnoreCase(resultado);
    }

    public boolean isColisionCausal() {
        return "COLISION_CAUSAL".equalsIgnoreCase(resultado);
    }

    public boolean isEventIdDuplicado() {
        return "EVENT_ID_DUPLICADO".equalsIgnoreCase(resultado);
    }
}
