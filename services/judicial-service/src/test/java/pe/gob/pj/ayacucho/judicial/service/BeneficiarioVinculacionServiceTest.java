package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.client.BeneficiaryEligibilityDto;
import pe.gob.pj.ayacucho.judicial.beneficiary.client.IdentityUserClient;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.CorregirVinculacionUsuarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.DesvincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.VincularUsuarioBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.service.BeneficiarioVinculacionService;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioYaVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioDestinoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioYaVinculadoException;

import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("BeneficiarioVinculacionService — Pruebas Unitarias")
class BeneficiarioVinculacionServiceTest {

    @Mock
    private BeneficiarioRepository beneficiarioRepository;

    @Mock
    private IdentityUserClient identityUserClient;

    @Mock
    private AuditoriaJudicialService auditoria;

    @Mock
    private TransactionTemplate transactionTemplate;

    private ObjectMapper objectMapper;
    private BeneficiarioVinculacionService service;

    private UUID actorId;
    private UUID targetUserId;
    private UUID otherUserId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        objectMapper = new ObjectMapper();
        service = new BeneficiarioVinculacionService(
                beneficiarioRepository,
                identityUserClient,
                auditoria,
                transactionTemplate,
                objectMapper);
        actorId = UUID.randomUUID();
        targetUserId = UUID.randomUUID();
        otherUserId = UUID.randomUUID();

        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<Object> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
    }

    private Beneficiario buildBeneficiario(Long id, UUID linkedUser) {
        return Beneficiario.builder()
                .idBeneficiario(id)
                .dni("44556677")
                .nombres("Ana María")
                .apellidos("Quispe Mendoza")
                .correo("ana.quispe@example.com")
                .idUsuario(linkedUser)
                .build();
    }

    @Test
    @DisplayName("Vinculación inicial consulta Identity ANTES del lock DB, persiste y audita sin DNI")
    void vincularUsuario_exitoso_consultaIdentityAntesDeLockYNoFiltraDni() throws Exception {
        Beneficiario sinVinculo = buildBeneficiario(10L, null);
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt-token", "corr-1"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        when(beneficiarioRepository.findByIdWithLock(10L)).thenReturn(Optional.of(sinVinculo));
        when(beneficiarioRepository.findByIdUsuario(targetUserId)).thenReturn(Optional.empty());
        when(beneficiarioRepository.saveAndFlush(any(Beneficiario.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        BeneficiarioResponse response = service.vincularUsuario(
                10L,
                new VincularUsuarioBeneficiarioRequest(targetUserId, "Validación presencial de identidad"),
                actorId,
                "jwt-token",
                "corr-1",
                "10.10.0.5");

        assertThat(response.idUsuario()).isEqualTo(targetUserId);

        InOrder order = inOrder(identityUserClient, beneficiarioRepository, auditoria);
        order.verify(identityUserClient).getBeneficiaryEligibility(targetUserId, "jwt-token", "corr-1");
        order.verify(beneficiarioRepository).findByIdWithLock(10L);
        order.verify(beneficiarioRepository).saveAndFlush(sinVinculo);
        ArgumentCaptor<String> detalleCaptor = ArgumentCaptor.forClass(String.class);
        order.verify(auditoria).registrar(
                eq(actorId),
                eq("BENEFICIARIO_USUARIO_VINCULADO"),
                eq("beneficiario"),
                eq("10"),
                detalleCaptor.capture(),
                eq("10.10.0.5"));

        String rawDetalle = detalleCaptor.getValue();
        assertThat(rawDetalle).doesNotContain("44556677");
        assertThat(rawDetalle).doesNotContain("ana.quispe@example.com");
        assertThat(rawDetalle).doesNotContain("jwt-token");
        JsonNode json = objectMapper.readTree(rawDetalle);
        assertThat(json.get("operacion").asText()).isEqualTo("VINCULACION_INICIAL");
        assertThat(json.get("idUsuarioAnterior").isNull()).isTrue();
        assertThat(json.get("idUsuarioNuevo").asText()).isEqualTo(targetUserId.toString());
        assertThat(json.get("motivo").asText()).isEqualTo("Validación presencial de identidad");
    }

    @Test
    @DisplayName("Rechaza autovinculación, cuenta inactiva, sin rol BENEFICIARIO y cuenta híbrida (422) sin tocar BD")
    void vincularUsuario_cuentasNoElegibles_rechazaSinAbrirTx() {
        // Autovinculación
        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(actorId, null),
                actorId, "jwt", "c1", "127.0.0.1"))
                .isInstanceOf(UsuarioDestinoInvalidoException.class);
        verifyNoInteractions(identityUserClient, beneficiarioRepository, auditoria);

        // Cuenta inactiva
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c2"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, false, true, true));
        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c2", "127.0.0.1"))
                .isInstanceOf(UsuarioDestinoInvalidoException.class);

        // Sin rol BENEFICIARIO
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c3"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, false, false));
        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c3", "127.0.0.1"))
                .isInstanceOf(UsuarioDestinoInvalidoException.class);

        // Cuenta híbrida (BENEFICIARIO + PERSONAL_JUDICIAL)
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c4"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, false));
        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c4", "127.0.0.1"))
                .isInstanceOf(UsuarioDestinoInvalidoException.class);

        verifyNoInteractions(beneficiarioRepository, auditoria);
    }

    @Test
    @DisplayName("Falla cerrado (503) cuando Identity Service no está disponible sin abrir lock DB")
    void vincularUsuario_identityNoDisponible_failClosed() {
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c5"))
                .thenThrow(new IdentityServiceUnavailableException("timeout"));

        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c5", "127.0.0.1"))
                .isInstanceOf(IdentityServiceUnavailableException.class);
        verifyNoInteractions(beneficiarioRepository, auditoria);
    }

    @Test
    @DisplayName("Impide sobrescritura silenciosa en PUT (409 BeneficiarioYaVinculadoException)")
    void vincularUsuario_yaVinculado_lanza409() {
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c1"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        when(beneficiarioRepository.findByIdWithLock(10L))
                .thenReturn(Optional.of(buildBeneficiario(10L, otherUserId)));

        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c1", "127.0.0.1"))
                .isInstanceOf(BeneficiarioYaVinculadoException.class);
        verifyNoInteractions(auditoria);
    }

    @Test
    @DisplayName("Convierte conflicto UNIQUE beneficiario_id_usuario_key en UsuarioYaVinculadoException (409)")
    void vincularUsuario_conflictoUniqueCarrera_lanzaUsuarioYaVinculado() {
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c1"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        when(beneficiarioRepository.findByIdWithLock(10L))
                .thenReturn(Optional.of(buildBeneficiario(10L, null)));
        when(beneficiarioRepository.findByIdUsuario(targetUserId)).thenReturn(Optional.empty());

        SQLException sqlEx = new SQLException(
                "duplicate key value violates unique constraint \"beneficiario_id_usuario_key\"",
                "23505");
        when(beneficiarioRepository.saveAndFlush(any(Beneficiario.class)))
                .thenThrow(new DataIntegrityViolationException("unique violation", sqlEx));

        assertThatThrownBy(() -> service.vincularUsuario(
                10L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c1", "127.0.0.1"))
                .isInstanceOf(UsuarioYaVinculadoException.class);
        verifyNoInteractions(auditoria);
    }

    @Test
    @DisplayName("Beneficiario inexistente lanza BeneficiarioNotFoundException (404)")
    void vincularUsuario_noExiste_lanza404() {
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c1"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        when(beneficiarioRepository.findByIdWithLock(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.vincularUsuario(
                999L, new VincularUsuarioBeneficiarioRequest(targetUserId, null),
                actorId, "jwt", "c1", "127.0.0.1"))
                .isInstanceOf(BeneficiarioNotFoundException.class);
    }

    @Test
    @DisplayName("Corrección valida precondición idUsuarioActualEsperado, elegibilidad del nuevo usuario y audita")
    void corregirVinculacion_validacionesYExito() throws Exception {
        // Rechaza nuevo == actual antes de llamar Identity
        assertThatThrownBy(() -> service.corregirVinculacion(
                10L,
                new CorregirVinculacionUsuarioRequest(otherUserId, otherUserId, "Motivo suficientemente largo"),
                actorId, "jwt", "c1", "10.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(identityUserClient);

        // Rechaza precondición no coincidente (409)
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c2"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        UUID distintoActual = UUID.randomUUID();
        when(beneficiarioRepository.findByIdWithLock(10L))
                .thenReturn(Optional.of(buildBeneficiario(10L, distintoActual)));

        assertThatThrownBy(() -> service.corregirVinculacion(
                10L,
                new CorregirVinculacionUsuarioRequest(otherUserId, targetUserId, "Error material de vinculación"),
                actorId, "jwt", "c2", "10.0.0.1"))
                .isInstanceOf(BeneficiarioYaVinculadoException.class);

        // Exitoso cuando coincide
        when(identityUserClient.getBeneficiaryEligibility(targetUserId, "jwt", "c3"))
                .thenReturn(new BeneficiaryEligibilityDto(targetUserId, true, true, true));
        Beneficiario actual = buildBeneficiario(10L, otherUserId);
        when(beneficiarioRepository.findByIdWithLock(10L)).thenReturn(Optional.of(actual));
        when(beneficiarioRepository.findByIdUsuario(targetUserId)).thenReturn(Optional.empty());
        when(beneficiarioRepository.saveAndFlush(any(Beneficiario.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        BeneficiarioResponse res = service.corregirVinculacion(
                10L,
                new CorregirVinculacionUsuarioRequest(otherUserId, targetUserId, "Corrección por cambio de cuenta"),
                actorId, "jwt", "c3", "10.0.0.1");

        assertThat(res.idUsuario()).isEqualTo(targetUserId);
        ArgumentCaptor<String> detalleCaptor = ArgumentCaptor.forClass(String.class);
        verify(auditoria).registrar(
                eq(actorId), eq("BENEFICIARIO_USUARIO_CORREGIDO"), eq("beneficiario"), eq("10"),
                detalleCaptor.capture(), eq("10.0.0.1"));
        JsonNode json = objectMapper.readTree(detalleCaptor.getValue());
        assertThat(json.get("idUsuarioAnterior").asText()).isEqualTo(otherUserId.toString());
        assertThat(json.get("idUsuarioNuevo").asText()).isEqualTo(targetUserId.toString());
    }

    @Test
    @DisplayName("Desvinculación opera sin depender de Identity Service y exige estado previo válido")
    void desvincularUsuario_sinLlamarIdentity() throws Exception {
        // Sin vínculo previo -> EstadoInvalidoException (422)
        when(beneficiarioRepository.findByIdWithLock(10L))
                .thenReturn(Optional.of(buildBeneficiario(10L, null)));
        assertThatThrownBy(() -> service.desvincularUsuario(
                10L,
                new DesvincularUsuarioBeneficiarioRequest(otherUserId, "Baja solicitada por mesa de partes"),
                actorId, "10.0.0.2"))
                .isInstanceOf(EstadoInvalidoException.class);

        // Con vínculo previo coincidente -> idUsuario = null + auditoría
        Beneficiario vinculado = buildBeneficiario(10L, otherUserId);
        when(beneficiarioRepository.findByIdWithLock(10L)).thenReturn(Optional.of(vinculado));
        when(beneficiarioRepository.saveAndFlush(any(Beneficiario.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        BeneficiarioResponse res = service.desvincularUsuario(
                10L,
                new DesvincularUsuarioBeneficiarioRequest(otherUserId, "Solicitud expresa de baja del acceso"),
                actorId, "10.0.0.2");

        assertThat(res.idUsuario()).isNull();
        verifyNoInteractions(identityUserClient);
        verify(auditoria).registrar(
                eq(actorId),
                eq("BENEFICIARIO_USUARIO_DESVINCULADO"),
                eq("beneficiario"),
                eq("10"),
                any(),
                eq("10.0.0.2"));
    }
}
