package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.BeneficiarioExpediente;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CrearAsociacionRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.AsociacionService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.domain.ExpedienteValidator;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TASK-UX-03 (C, F, G): coherencia del número de expediente, correspondencia de identificadores verificados al
 * asociar y formato de los datos del beneficiario.
 */
@DisplayName("TASK-UX-03 — Expediente, asociación y beneficiario")
class TaskUx03ExpedienteYAsociacionTest {

    @Nested
    @DisplayName("ExpedienteValidator: coherencia de todos los segmentos")
    class CoherenciaExpediente {

        private Expediente exp(String numero, String distrito, String organo, String especialidad) {
            return Expediente.builder().numeroExpediente(numero).anio(2026).codigoDistritoJudicial(distrito)
                .tipoOrgano(organo).especialidad(especialidad).numeroJuzgado("01").build();
        }

        @Test
        @DisplayName("acepta atributos coherentes con el número (sin distinguir mayúsculas en letras)")
        void coherente() {
            assertThatCode(() -> ExpedienteValidator.validarCoherencia(
                exp("00999-2026-0-0501-JR-CI-01", "0501", "jr", "CI"))).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("rechaza distrito, órgano o especialidad que contradicen el número")
        void incoherente() {
            assertThatThrownBy(() -> ExpedienteValidator.validarCoherencia(
                exp("00999-2026-0-0501-JR-CI-01", "AYAC", "JR", "CI")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("distrito");
            assertThatThrownBy(() -> ExpedienteValidator.validarCoherencia(
                exp("00999-2026-0-0501-JR-CI-01", "0501", "JE", "CI")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("órgano");
            assertThatThrownBy(() -> ExpedienteValidator.validarCoherencia(
                exp("00999-2026-0-0501-JR-CI-01", "0501", "JR", "CIVIL")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("especialidad");
        }

        @Test
        @DisplayName("normaliza el número a su forma canónica en mayúsculas")
        void normaliza() {
            assertThat(ExpedienteValidator.normalizar("  00999-2026-0-0501-jr-ci-01 "))
                .isEqualTo("00999-2026-0-0501-JR-CI-01");
        }
    }

    @Nested
    @ExtendWith(MockitoExtension.class)
    @MockitoSettings(strictness = Strictness.LENIENT)
    @DisplayName("AsociacionService.crear: identificadores verificados y relación controlada")
    class CrearAsociacion {

        @Mock private BeneficiarioExpedienteRepository asociacionRepository;
        @Mock private BeneficiarioRepository beneficiarioRepository;
        @Mock private ExpedienteRepository expedienteRepository;
        @Mock private AuditoriaJudicialService auditoria;
        private AsociacionService service;

        @BeforeEach
        void setUp() {
            service = new AsociacionService(asociacionRepository, beneficiarioRepository, expedienteRepository,
                auditoria, new ObjectMapper());
            when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(
                Beneficiario.builder().idBeneficiario(10L).dni("45128934").nombres("Ana").apellidos("Rojas").build()));
            when(expedienteRepository.findById(20L)).thenReturn(Optional.of(
                Expediente.builder().idExpediente(20L).numeroExpediente("00999-2026-0-0501-JR-CI-01").anio(2026).build()));
            when(asociacionRepository.findAsociacionActiva(20L, 10L)).thenReturn(Optional.empty());
            when(asociacionRepository.save(any(BeneficiarioExpediente.class))).thenAnswer(inv -> {
                BeneficiarioExpediente a = inv.getArgument(0);
                a.setIdRelacion(77L);
                return a;
            });
        }

        private CrearAsociacionRequest req(String relacion, String numero, String dni) {
            return new CrearAsociacionRequest(10L, 20L, relacion, null, null, null, numero, dni);
        }

        @Test
        @DisplayName("crea la asociación si los identificadores verificados coinciden y normaliza la relación")
        void coinciden() {
            service.crear(req("demandante", "00999-2026-0-0501-jr-ci-01", "45128934"), UUID.randomUUID(), "127.0.0.1");
            ArgumentCaptor<BeneficiarioExpediente> captor = ArgumentCaptor.forClass(BeneficiarioExpediente.class);
            verify(asociacionRepository).save(captor.capture());
            assertThat(captor.getValue().getRelacionExpediente()).isEqualTo("DEMANDANTE");
        }

        @Test
        @DisplayName("rechaza si el expediente no corresponde al número verificado")
        void expedienteNoCorresponde() {
            assertThatThrownBy(() -> service.crear(req("DEMANDANTE", "00998-2026-0-0501-JR-CI-01", "45128934"),
                UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("número de expediente verificado");
            verify(asociacionRepository, never()).save(any());
        }

        @Test
        @DisplayName("rechaza si el beneficiario no corresponde al DNI verificado")
        void beneficiarioNoCorresponde() {
            assertThatThrownBy(() -> service.crear(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", "87654321"), UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DNI verificado");
            verify(asociacionRepository, never()).save(any());
        }

        @ParameterizedTest
        @org.junit.jupiter.params.provider.CsvSource(value = {
            "NULL, 45128934, número de expediente verificado es obligatorio",
            "'   ', 45128934, número de expediente verificado es obligatorio",
            "00999-2026-0-0501-JR-CI-01, NULL, DNI verificado del beneficiario es obligatorio",
            "00999-2026-0-0501-JR-CI-01, '  ', DNI verificado del beneficiario es obligatorio"
        }, nullValues = "NULL")
        @DisplayName("TASK-UX-03C (D5): sin identificadores verificados no se crea la asociación (no se omite la verificación)")
        void identificadoresVerificadosObligatorios(String numero, String dni, String mensaje) {
            assertThatThrownBy(() -> service.crear(req("DEMANDANTE", numero, dni), UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(mensaje);
            verify(asociacionRepository, never()).save(any());
        }

        /** Beneficiario con el DNI realmente almacenado en la columna dni (VARCHAR(8) en el esquema V13). */
        private void beneficiarioRegistrado(String dni) {
            when(beneficiarioRepository.findById(10L)).thenReturn(Optional.of(Beneficiario.builder()
                .idBeneficiario(10L).dni(dni)
                .nombres("Ana").apellidos("Rojas").build()));
        }

        @ParameterizedTest(name = "[{index}] {0}")
        @ValueSource(strings = {"45128934", "00000001"})
        @DisplayName("TASK-UX-03C-FIX-01: acepta el DNI registrado del beneficiario")
        void aceptaIdentificadorRegistrado(String identificador) {
            beneficiarioRegistrado(identificador);
            CrearAsociacionRequest request = req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", identificador);

            assertThat(Validation.buildDefaultValidatorFactory().getValidator().validate(request)).isEmpty();
            assertThatCode(() -> service.crear(request, UUID.randomUUID(), "127.0.0.1")).doesNotThrowAnyException();
            verify(asociacionRepository).save(any(BeneficiarioExpediente.class));
        }

        @ParameterizedTest(name = "[{index}] registrado {0}, enviado {1}")
        @org.junit.jupiter.params.provider.CsvSource({
            // Formato válido pero de OTRO beneficiario: no basta con tener 8 dígitos.
            "45128934, 87654321",
            "45128934, 4512893",
            "45128934, 451289345",
            "45128934, 4512893A"
        })
        @DisplayName("TASK-UX-03C-FIX-01: rechaza un DNI que no corresponde exactamente al beneficiario seleccionado")
        void rechazaIdentificadorQueNoCorresponde(String registrado, String enviado) {
            beneficiarioRegistrado(registrado);
            assertThatThrownBy(() -> service.crear(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", enviado),
                    UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no corresponde al DNI verificado");
            verify(asociacionRepository, never()).save(any());
        }

        @Test
        @DisplayName("TASK-UX-03C-FIX-01: el DTO rechaza el DNI vacío y el que supera 8 caracteres (V13)")
        void dtoRechazaVacioYExcesoDeLongitud() {
            Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
            for (String vacio : new String[] {null, "", "   "}) {
                assertThat(validator.validate(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", vacio)))
                    .extracting(v -> v.getPropertyPath().toString())
                    .containsExactly("dniBeneficiarioVerificado");
            }
            assertThat(validator.validate(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", "4".repeat(8)))).isEmpty();
            assertThat(validator.validate(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", "4".repeat(9))))
                .extracting(v -> v.getPropertyPath().toString() + ": " + v.getMessage())
                .containsExactly("dniBeneficiarioVerificado: El DNI verificado del beneficiario no puede superar 8 caracteres");
        }

        @Test
        @DisplayName("TASK-UX-03C-FIX-01: el servicio tampoco acepta un identificador excesivo aunque se omita la validación del DTO")
        void servicioRechazaExcesoDeLongitud() {
            assertThatThrownBy(() -> service.crear(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", "4".repeat(9)),
                    UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no corresponde al DNI verificado");
            verify(asociacionRepository, never()).save(any());
        }

        @Test
        @DisplayName("TASK-UX-03C (D5): el DTO exige ambos identificadores verificados (Bean Validation)")
        void dtoExigeIdentificadoresVerificados() {
            Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
            assertThat(validator.validate(new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null, null, null, null)))
                .extracting(v -> v.getPropertyPath().toString())
                .contains("numeroExpedienteVerificado", "dniBeneficiarioVerificado");
            assertThat(validator.validate(req("DEMANDANTE", "00999-2026-0-0501-JR-CI-01", "45128934"))).isEmpty();
        }

        @Test
        @DisplayName("TASK-UX-03C (D4): la observación opcional se valida con la regla del formulario")
        void observacionConRegla() {
            assertThatThrownBy(() -> service.crear(new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null,
                    "Ver <script>", "00999-2026-0-0501-JR-CI-01", "45128934"), UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("observacion");
            verify(asociacionRepository, never()).save(any());
            assertThatCode(() -> service.crear(new CrearAsociacionRequest(10L, 20L, "DEMANDANTE", null, null,
                    "Según Res. N.° 5-2026, folio 3", "00999-2026-0-0501-JR-CI-01", "45128934"), UUID.randomUUID(), "127.0.0.1"))
                .doesNotThrowAnyException();
        }

        @ParameterizedTest
        @ValueSource(strings = {"Demandante 1", "cualquier texto!", "<b>", "   "})
        @DisplayName("rechaza relaciones con texto arbitrario")
        void relacionArbitraria(String relacion) {
            assertThatThrownBy(() -> service.crear(req(relacion, null, null), UUID.randomUUID(), "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("relación");
            verify(asociacionRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("RegistrarBeneficiarioRequest: formato de nombres, teléfono y correo")
    class FormatoBeneficiario {

        private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

        private RegistrarBeneficiarioRequest req(String nombres, String apellidos, String telefono, String correo) {
            return new RegistrarBeneficiarioRequest("45128934", nombres, apellidos, telefono, correo, null);
        }

        @Test
        @DisplayName("acepta nombres legítimos con tildes, ñ, apóstrofos, guiones y partículas")
        void nombresLegitimos() {
            assertThat(validator.validate(req("María-José", "De la Cruz O'Higgins Ñahui", "+51 966 123 456",
                "maria@dominio.pe"))).isEmpty();
            assertThat(validator.validate(req("José", "Pérez", null, null))).isEmpty();
            assertThat(validator.validate(req("José", "Pérez", "", null))).isEmpty();
        }

        @ParameterizedTest
        @ValueSource(strings = {"Juan2", "Ana_", "@Luis", "123", "María <b>"})
        @DisplayName("rechaza dígitos y símbolos arbitrarios en nombres")
        void nombresInvalidos(String nombres) {
            assertThat(validator.validate(req(nombres, "Pérez", null, null)))
                .anyMatch(v -> v.getPropertyPath().toString().equals("nombres"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"12345", "abc-def", "PHONE-TEST-001", "+51 9661234567890123"})
        @DisplayName("rechaza teléfonos sin el formato permitido")
        void telefonosInvalidos(String telefono) {
            assertThat(validator.validate(req("José", "Pérez", telefono, null)))
                .anyMatch(v -> v.getPropertyPath().toString().equals("telefono"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"sin-arroba", "a@b", "a@b.", "con espacio@dominio.pe"})
        @DisplayName("rechaza correos con estructura inválida")
        void correosInvalidos(String correo) {
            assertThat(validator.validate(req("José", "Pérez", null, correo)))
                .anyMatch(v -> v.getPropertyPath().toString().equals("correo"));
        }
    }
}
