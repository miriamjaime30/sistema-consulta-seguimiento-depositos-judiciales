package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;

/**
 * DTO mínimo de respuesta para búsqueda de beneficiario por DNI.
 * Evita exponer teléfono, correo o dirección cuando solo se requiere identificar al beneficiario.
 */
public record BeneficiarioBusquedaResponse(
    Long idBeneficiario,
    String dni,
    String nombres,
    String apellidos
) {
    public static BeneficiarioBusquedaResponse from(Beneficiario b) {
        return new BeneficiarioBusquedaResponse(
            b.getIdBeneficiario(),
            b.getDni(),
            b.getNombres(),
            b.getApellidos()
        );
    }
}
