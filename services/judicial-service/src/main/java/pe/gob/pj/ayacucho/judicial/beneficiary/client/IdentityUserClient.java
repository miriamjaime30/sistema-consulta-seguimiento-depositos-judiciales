package pe.gob.pj.ayacucho.judicial.beneficiary.client;

import java.util.UUID;

/**
 * Puerto de consulta hacia {@code identity-service} para validar elegibilidad de cuentas
 * antes de vincularlas con un beneficiario judicial.
 */
public interface IdentityUserClient {

    /**
     * Consulta la elegibilidad de la cuenta {@code idUsuario} propagando el token Bearer
     * del operador autenticado y el identificador de correlación.
     */
    BeneficiaryEligibilityDto getBeneficiaryEligibility(UUID idUsuario, String bearerToken, String correlationId);
}
