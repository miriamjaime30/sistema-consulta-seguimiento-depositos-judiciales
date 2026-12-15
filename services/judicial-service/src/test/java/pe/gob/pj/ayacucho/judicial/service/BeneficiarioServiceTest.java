package pe.gob.pj.ayacucho.judicial.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioService;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("BeneficiarioService — Pruebas Unitarias")
class BeneficiarioServiceTest {

    @Mock
    private BeneficiarioRepository beneficiarioRepository;

    @Mock
    private AuditoriaJudicialService auditoria;

    @InjectMocks
    private BeneficiarioService beneficiarioService;

    private RegistrarBeneficiarioRequest request;
    private Beneficiario beneficiarioPersistido;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        idUsuario = UUID.randomUUID();
        request = new RegistrarBeneficiarioRequest(
            "TESTDNI1",
            "Juan",
            "Pérez Quispe",
            "PHONE-TEST-001",
            "beneficiary@example.test",
            "Jr. 28 de Julio 123"
        );
        beneficiarioPersistido = Beneficiario.builder()
            .idBeneficiario(1L)
            .dni("TESTDNI1")
            .nombres("Juan")
            .apellidos("Pérez Quispe")
            .telefono("PHONE-TEST-001")
            .correo("beneficiary@example.test")
            .direccion("Jr. 28 de Julio 123")
            .build();
    }

    @Test
    @DisplayName("TASK-UX-03C (D4): la dirección opcional se valida con la regla del formulario; vacía o habitual se admite")
    void registrar_direccionConSimbolosNoPermitidos_rechazaSinPersistir() {
        RegistrarBeneficiarioRequest conSimbolos = new RegistrarBeneficiarioRequest(
            "TESTDNI1", "Juan", "Pérez Quispe", null, null, "Jr. Lima <script>");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> beneficiarioService.registrar(conSimbolos, idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("direccion");
        verify(beneficiarioRepository, org.mockito.Mockito.never()).save(any());

        when(beneficiarioRepository.findByDni("TESTDNI1")).thenReturn(Optional.empty());
        when(beneficiarioRepository.save(any(Beneficiario.class))).thenReturn(beneficiarioPersistido);
        for (String valida : new String[] {null, "   ", "Mz. B Lt. 5, Urb. San Juan N.° 12 - Dpto. 3/A"}) {
            beneficiarioService.registrar(new RegistrarBeneficiarioRequest(
                "TESTDNI1", "Juan", "Pérez Quispe", null, null, valida), idUsuario, "127.0.0.1");
        }
        verify(beneficiarioRepository, org.mockito.Mockito.times(3)).save(any(Beneficiario.class));
    }

    @Test
    @DisplayName("Registrar beneficiario con DNI nuevo debe persistir y registrar auditoría")
    void registrar_dniNuevo_persisteYAudita() {
        when(beneficiarioRepository.findByDni("TESTDNI1")).thenReturn(Optional.empty());
        when(beneficiarioRepository.save(any(Beneficiario.class))).thenReturn(beneficiarioPersistido);

        BeneficiarioResponse response = beneficiarioService.registrar(request, idUsuario, "127.0.0.1");

        assertThat(response).isNotNull();
        assertThat(response.idBeneficiario()).isEqualTo(1L);
        assertThat(response.dni()).isEqualTo("TESTDNI1");
        assertThat(response.nombres()).isEqualTo("Juan");

        verify(beneficiarioRepository).save(any(Beneficiario.class));
        verify(auditoria).registrar(eq(idUsuario), eq("BENEFICIARIO_REGISTRADO"), eq("beneficiario"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Registrar con DNI duplicado debe lanzar DataIntegrityViolationException y no guardar")
    void registrar_dniDuplicado_lanzaExcepcion() {
        when(beneficiarioRepository.findByDni("TESTDNI1")).thenReturn(Optional.of(beneficiarioPersistido));

        assertThatThrownBy(() -> beneficiarioService.registrar(request, idUsuario, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class)
            .hasMessageContaining("DNI");

        verify(beneficiarioRepository, never()).save(any());
        verify(auditoria, never()).registrar(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("buscarPorId existente debe retornar beneficiario")
    void buscarPorId_existente_retornaBeneficiario() {
        when(beneficiarioRepository.findById(1L)).thenReturn(Optional.of(beneficiarioPersistido));

        BeneficiarioResponse response = beneficiarioService.buscarPorId(1L);

        assertThat(response).isNotNull();
        assertThat(response.idBeneficiario()).isEqualTo(1L);
    }

    @Test
    @DisplayName("buscarPorId inexistente debe lanzar BeneficiarioNotFoundException")
    void buscarPorId_inexistente_lanzaExcepcion() {
        when(beneficiarioRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> beneficiarioService.buscarPorId(99L))
            .isInstanceOf(BeneficiarioNotFoundException.class);
    }
}
