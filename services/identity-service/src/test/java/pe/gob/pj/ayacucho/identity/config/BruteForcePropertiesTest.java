package pe.gob.pj.ayacucho.identity.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Pruebas Unitarias: BruteForceProperties (OBS-04)")
class BruteForcePropertiesTest {

    @Test
    @DisplayName("Debe contener valores predeterminados conformes a OBS-04")
    void defaultValuesConformToSpecifications() {
        BruteForceProperties properties = new BruteForceProperties();

        // OBS-04: Umbral de 5 intentos fallidos
        assertThat(properties.getMaxAttempts()).isEqualTo(5);

        // OBS-04: Bloqueo temporal de 30 minutos
        assertThat(properties.getLockDurationMinutes()).isEqualTo(30);

        // Ventana de observación de 15 minutos
        assertThat(properties.getWindowMinutes()).isEqualTo(15);
    }

    @Test
    @DisplayName("Permite parametrizar valores mediante setters")
    void allowCustomConfiguration() {
        BruteForceProperties properties = new BruteForceProperties();
        properties.setMaxAttempts(10);
        properties.setLockDurationMinutes(60);
        properties.setWindowMinutes(30);

        assertThat(properties.getMaxAttempts()).isEqualTo(10);
        assertThat(properties.getLockDurationMinutes()).isEqualTo(60);
        assertThat(properties.getWindowMinutes()).isEqualTo(30);
    }
}
