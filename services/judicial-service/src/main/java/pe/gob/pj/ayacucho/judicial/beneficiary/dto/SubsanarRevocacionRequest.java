package pe.gob.pj.ayacucho.judicial.beneficiary.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * DTO de entrada para subsanar y reenviar a validación una solicitud de revocación OBSERVADA.
 */
public record SubsanarRevocacionRequest(

    @NotBlank(message = "La respuesta a la observación es obligatoria")
    @Size(max = 500, message = "La respuesta a la observación no puede exceder los 500 caracteres")
    String respuesta,

    Boolean presentaDocumento,

    @Pattern(
        regexp = "^$|^[0-9a-fA-F]{64}$",
        message = "El hash SHA-256 del documento sustento debe tener exactamente 64 caracteres hexadecimales"
    )
    String documentoHashSha256
) {
    public SubsanarRevocacionRequest(String respuesta) {
        this(respuesta, false, null);
    }

    public SubsanarRevocacionRequest(String respuesta, String documentoHashSha256) {
        this(respuesta, documentoHashSha256 != null && !documentoHashSha256.isBlank(), documentoHashSha256);
    }

    @AssertTrue(message = "El hash SHA-256 es obligatorio cuando se presenta un documento de sustento")
    public boolean isDocumentoHashCoherente() {
        if (!Boolean.TRUE.equals(presentaDocumento)) {
            return true;
        }
        return documentoHashSha256 != null && !documentoHashSha256.isBlank();
    }
}
