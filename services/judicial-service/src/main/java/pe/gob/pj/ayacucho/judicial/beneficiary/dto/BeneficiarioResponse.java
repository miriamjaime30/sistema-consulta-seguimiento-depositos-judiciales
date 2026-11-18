package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;

import java.time.Instant;
import java.util.UUID;

/**
 * DTO de respuesta para un beneficiario judicial.
 * Incluye DNI únicamente en contexto autorizado (personal judicial).
 */
public record BeneficiarioResponse(
    Long idBeneficiario,
    UUID idUsuario,
    String dni,
    String nombres,
    String apellidos,
    String telefono,
    String correo,
    String direccion,
    Instant creadoEn
) {
    public static BeneficiarioResponse from(Beneficiario b) {
        return new BeneficiarioResponse(
            b.getIdBeneficiario(),
            b.getIdUsuario(),
            b.getDni(),
            b.getNombres(),
            b.getApellidos(),
            b.getTelefono(),
            b.getCorreo(),
            b.getDireccion(),
            b.getCreadoEn()
        );
    }
}
