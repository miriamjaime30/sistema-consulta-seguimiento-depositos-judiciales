package pe.gob.pj.ayacucho.judicial.deposit.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

/**
 * DTO para crear una nueva versión de un depósito (CU-05).
 */
public record NuevaVersionDepositoRequest(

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

    @NotBlank(message = "El depositante es obligatorio")
    @Size(max = 150)
    String depositante,

    @NotNull(message = "El monto es obligatorio")
    @DecimalMin(value = "0.01", message = "El monto debe ser mayor a cero")
    BigDecimal monto,

    @NotBlank(message = "La moneda es obligatoria")
    @Size(max = 10)
    String moneda,

    @Size(max = 200)
    String motivoDeposito,

    @NotBlank(message = "El motivo del cambio de versión es obligatorio")
    String motivoCambio
) {}
