package pe.gob.pj.ayacucho.identity.dto.user;

import java.util.UUID;

/**
 * DTO mínimo de verificación inter-servicio para validar si una cuenta de Identity Service
 * es elegible para ser vinculada a un registro de beneficiario en {@code judicial-service}.
 *
 * <p>Expone únicamente los atributos indispensables sin revelar el listado completo de roles
 * ni PII adicional (correo, username, etc.).</p>
 *
 * @param idUsuario             identificador UUID del usuario en identity-service
 * @param activo                estado activo de la cuenta ({@code estado = TRUE})
 * @param tieneRolBeneficiario indica si posee el rol canónico {@code BENEFICIARIO}
 * @param soloRolBeneficiario   indica si posee exclusivamente el rol {@code BENEFICIARIO} sin otros roles
 */
public record BeneficiaryEligibilityResponse(
        UUID idUsuario,
        boolean activo,
        boolean tieneRolBeneficiario,
        boolean soloRolBeneficiario
) {
}
