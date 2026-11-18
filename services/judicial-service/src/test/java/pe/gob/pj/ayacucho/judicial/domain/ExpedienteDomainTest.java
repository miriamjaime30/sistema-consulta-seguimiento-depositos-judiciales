package pe.gob.pj.ayacucho.judicial.domain;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.domain.ExpedienteValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExpedienteDomainTest {

    @Test
    @DisplayName("Debe validar exitosamente el formato estándar de expediente del Poder Judicial")
    void debeValidarFormatoEstandarValido() {
        String num1 = "00347-2024-0-1501-JR-FA-01";
        String num2 = "01234-2023-0-AYAC-JR-PE-02";
        String num3 = "00012-2025-1-1501-SP-CI-01";

        assertTrue(ExpedienteValidator.esFormatoValido(num1));
        assertTrue(ExpedienteValidator.esFormatoValido(num2));
        assertTrue(ExpedienteValidator.esFormatoValido(num3));
    }

    @Test
    @DisplayName("Debe preservar ceros a la izquierda en el identificador textual y número de juzgado")
    void debePreservarCerosALaIzquierda() {
        String numero = "00045-2024-0-AYAC-JR-FA-03";
        Expediente exp = Expediente.builder()
            .numeroExpediente(numero)
            .anio(2024)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("03")
            .build();

        assertEquals("00045-2024-0-AYAC-JR-FA-03", exp.getNumeroExpediente());
        assertEquals("03", exp.getNumeroJuzgado());
        assertDoesNotThrow(() -> ExpedienteValidator.validarCoherencia(exp));
    }

    @Test
    @DisplayName("Debe rechazar formatos de expediente incompletos, vacíos o mal formados")
    void debeRechazarFormatosInvalidos() {
        assertFalse(ExpedienteValidator.esFormatoValido(null));
        assertFalse(ExpedienteValidator.esFormatoValido(""));
        assertFalse(ExpedienteValidator.esFormatoValido("   "));
        assertFalse(ExpedienteValidator.esFormatoValido("EXP-2024-001")); // formato no judicial
        assertFalse(ExpedienteValidator.esFormatoValido("00347-2024-JR-FA-01")); // faltan bloques
        assertFalse(ExpedienteValidator.esFormatoValido("00347-AAAA-0-1501-JR-FA-01")); // año con letras
    }

    @Test
    @DisplayName("Debe detectar incoherencia cuando el año del número de expediente no coincide con el campo anio")
    void debeDetectarIncoherenciaEnAnio() {
        Expediente exp = Expediente.builder()
            .numeroExpediente("00347-2024-0-1501-JR-FA-01")
            .anio(2023) // Incoherente con 2024 del número
            .codigoDistritoJudicial("1501")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .build();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> ExpedienteValidator.validarCoherencia(exp));
        assertTrue(ex.getMessage().contains("no coincide con el campo año"));
    }

    @Test
    @DisplayName("Debe detectar incoherencia cuando el juzgado del número no coincide con el campo numeroJuzgado")
    void debeDetectarIncoherenciaEnJuzgado() {
        Expediente exp = Expediente.builder()
            .numeroExpediente("00347-2024-0-1501-JR-FA-01")
            .anio(2024)
            .codigoDistritoJudicial("1501")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("02") // Incoherente con 01 del número
            .build();

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> ExpedienteValidator.validarCoherencia(exp));
        assertTrue(ex.getMessage().contains("no coincide con el campo numeroJuzgado"));
    }
}
