package pe.gob.pj.ayacucho.judicial.deposit.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * DTO para registrar un nuevo depósito judicial con su primera versión (atómica).
 */
public record RegistrarDepositoRequest(

    @NotNull(message = "El ID del expediente es obligatorio")
    Long idExpediente,

    // Opcional: si se omite no se vincula a un beneficiario específico
    Long idBeneficiario,

    @NotBlank(message = "El número de depósito es obligatorio")
    @Size(max = 50, message = "El número de depósito no puede superar 50 caracteres")
    String numeroDeposito,

    @NotBlank(message = "El nombre del depositante es obligatorio")
    @Size(max = 150, message = "El depositante no puede superar 150 caracteres")
    String depositante,

    @Size(max = 10, message = "La moneda no puede superar 10 caracteres")
    String moneda,

    @NotNull(message = "El monto es obligatorio")
    @DecimalMin(value = "0.01", message = "El monto debe ser mayor a cero")
    BigDecimal monto,

    @NotNull(message = "La fecha de emisión es obligatoria")
    Instant fechaEmision,

    // Campos de la primera versión
    @NotBlank(message = "El órgano jurisdiccional es obligatorio")
    @Size(max = 150)
    String organoJurisdiccional,

    @NotBlank(message = "El secretario es obligatorio")
    @Size(max = 100)
    String secretario,

    @NotBlank(message = "El demandante es obligatorio")
    @Size(max = 150)
    String demandante,

    @NotBlank(message = "El demandado es obligatorio")
    @Size(max = 150)
    String demandado,

    @Size(max = 200)
    String motivoDeposito
) {}
