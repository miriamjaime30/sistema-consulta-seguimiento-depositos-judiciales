package pe.gob.pj.ayacucho.judicial.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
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
@DisplayName("ExpedienteService — Pruebas Unitarias")
class ExpedienteServiceTest {

    @Mock
    private ExpedienteRepository expedienteRepository;

    @Mock
    private AuditoriaJudicialService auditoria;

    @InjectMocks
    private ExpedienteService expedienteService;

    private RegistrarExpedienteRequest requestValido;
    private Expediente expedientePersistido;
    private UUID idUsuario;

    @BeforeEach
    void setUp() {
        idUsuario = UUID.randomUUID();
        requestValido = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01",
            2024,
            "AYAC",
            "JR",
            "FA",
            "01",
            "ALIMENTOS",
            "Dr. GARCIA",
            "Sra. LOPEZ"
        );
        expedientePersistido = Expediente.builder()
            .idExpediente(1L)
            .numeroExpediente("00347-2024-0-AYAC-JR-FA-01")
            .anio(2024)
            .codigoDistritoJudicial("AYAC")
            .tipoOrgano("JR")
            .especialidad("FA")
            .numeroJuzgado("01")
            .estado("EN_TRAMITE")
            .materia("ALIMENTOS")
            .build();
    }

    @Test
    @DisplayName("Registrar expediente con datos válidos debe persistir y retornar respuesta")
    void registrar_datosValidos_retornaRespuesta() {
        when(expedienteRepository.findByNumeroExpediente(anyString())).thenReturn(Optional.empty());
        when(expedienteRepository.save(any(Expediente.class))).thenReturn(expedientePersistido);

        ExpedienteResponse response = expedienteService.registrar(requestValido, idUsuario, "127.0.0.1");

        assertThat(response).isNotNull();
        assertThat(response.idExpediente()).isEqualTo(1L);
        assertThat(response.numeroExpediente()).isEqualTo("00347-2024-0-AYAC-JR-FA-01");
        verify(expedienteRepository).save(any(Expediente.class));
        verify(auditoria).registrar(eq(idUsuario), eq("EXPEDIENTE_REGISTRADO"), eq("expediente"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Registrar expediente con número duplicado debe lanzar DataIntegrityViolationException")
    void registrar_numeroDuplicado_lanzaExcepcion() {
        when(expedienteRepository.findByNumeroExpediente(anyString()))
            .thenReturn(Optional.of(expedientePersistido));

        assertThatThrownBy(() -> expedienteService.registrar(requestValido, idUsuario, "127.0.0.1"))
            .isInstanceOf(DataIntegrityViolationException.class);

        verify(expedienteRepository, never()).save(any());
    }

    @Test
    @DisplayName("Registrar con número en formato inválido debe lanzar IllegalArgumentException")
    void registrar_formatoNumeroInvalido_lanzaExcepcion() {
        RegistrarExpedienteRequest reqInvalido = new RegistrarExpedienteRequest(
            "NUMERO-INVALIDO",
            2024, "AYAC", "JR", "FA", "01", null, null, null
        );

        assertThatThrownBy(() -> expedienteService.registrar(reqInvalido, idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Formato de expediente inválido");
    }

    @Test
    @DisplayName("Registrar con incoherencia año en número vs campo anio debe lanzar excepción")
    void registrar_incoherenciaAnio_lanzaExcepcion() {
        RegistrarExpedienteRequest reqIncoherente = new RegistrarExpedienteRequest(
            "00347-2024-0-AYAC-JR-FA-01",
            2023, // año distinto al del número
            "AYAC", "JR", "FA", "01", null, null, null
        );

        assertThatThrownBy(() -> expedienteService.registrar(reqIncoherente, idUsuario, "127.0.0.1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Incoherencia en expediente");
    }

    @Test
    @DisplayName("buscarPorId con id inexistente debe lanzar ExpedienteNotFoundException")
    void buscarPorId_inexistente_lanzaExcepcion() {
        when(expedienteRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> expedienteService.buscarPorId(99L))
            .isInstanceOf(ExpedienteNotFoundException.class);
    }

    @Test
    @DisplayName("buscarPorNumero existente debe retornar respuesta")
    void buscarPorNumero_existente_retornaRespuesta() {
        when(expedienteRepository.findByNumeroExpediente("00347-2024-0-AYAC-JR-FA-01"))
            .thenReturn(Optional.of(expedientePersistido));

        ExpedienteResponse response = expedienteService.buscarPorNumero("00347-2024-0-AYAC-JR-FA-01");
        assertThat(response.idExpediente()).isEqualTo(1L);
    }
}
