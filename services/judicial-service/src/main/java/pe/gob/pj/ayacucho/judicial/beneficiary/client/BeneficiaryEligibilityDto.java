package pe.gob.pj.ayacucho.judicial.beneficiary.client;

import java.util.UUID;

/**
 * Proyección mínima devuelta por {@code identity-service} para evaluar si una cuenta
 * puede vincularse con un beneficiario judicial.
 */
public record BeneficiaryEligibilityDto(
        UUID idUsuario,
        boolean activo,
        boolean tieneRolBeneficiario,
        boolean soloRolBeneficiario
) {
}
