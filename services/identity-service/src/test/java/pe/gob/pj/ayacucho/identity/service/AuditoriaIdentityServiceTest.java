package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("Pruebas Unitarias: AuditoriaIdentityService (AC-01, RNF-SEC-06)")
class AuditoriaIdentityServiceTest {

    @Mock
    private AuditoriaIdentityRepository auditoriaRepository;

    private AuditoriaIdentityServiceImpl auditoriaService;

    @BeforeEach
    void setUp() {
        auditoriaService = new AuditoriaIdentityServiceImpl(auditoriaRepository, new ObjectMapper());
    }

    @Test
    @DisplayName("Registra evento en repositorio sanitizando contraseñas, hashes y tokens del JSON")
    void registraEventoSanitizandoCamposSensibles() {
        UUID operatorId = UUID.randomUUID();
        Map<String, Object> detalles = new HashMap<>();
        detalles.put("username", "operador.judicial");
        detalles.put("password", "Secret123!");
        detalles.put("password_hash", "$argon2id$v=19$m=65536...");
        detalles.put("refreshToken", "jwt-refresh-secret-token");
        detalles.put("secret", "master-secret");
        detalles.put("nombres", "Juan");

        auditoriaService.registrarEvento(
                operatorId,
                "admin",
                "USUARIO_CREADO",
                "usuario",
                "user-uuid-123",
                detalles,
                "192.168.1.10"
        );

        ArgumentCaptor<AuditoriaIdentity> captor = ArgumentCaptor.forClass(AuditoriaIdentity.class);
        verify(auditoriaRepository).save(captor.capture());

        AuditoriaIdentity saved = captor.getValue();
        assertThat(saved.getIdUsuarioOperacion()).isEqualTo(operatorId);
        assertThat(saved.getNombreUsuarioOperacion()).isEqualTo("admin");
        assertThat(saved.getOperacion()).isEqualTo("USUARIO_CREADO");
        assertThat(saved.getEntidad()).isEqualTo("usuario");
        assertThat(saved.getIdEntidad()).isEqualTo("user-uuid-123");
        assertThat(saved.getDireccionIp()).isEqualTo("192.168.1.10");

        String json = saved.getDetalles();
        assertThat(json).contains("\"username\":\"operador.judicial\"");
        assertThat(json).contains("\"nombres\":\"Juan\"");
        // Campos sensibles eliminados
        assertThat(json).doesNotContain("Secret123!");
        assertThat(json).doesNotContain("$argon2id");
        assertThat(json).doesNotContain("jwt-refresh-secret-token");
        assertThat(json).doesNotContain("master-secret");
        assertThat(json).doesNotContain("\"password\"");
        assertThat(json).doesNotContain("\"password_hash\"");
        assertThat(json).doesNotContain("\"refreshToken\"");
        assertThat(json).doesNotContain("\"secret\"");
    }

    @Test
    @DisplayName("Falla al guardar auditoría propaga la excepción garantizando atomicidad transaccional")
    void saveFailurePropagatesException() {
        org.mockito.Mockito.when(auditoriaRepository.save(org.mockito.ArgumentMatchers.any(AuditoriaIdentity.class)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("Error de BD simulado"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> auditoriaService.registrarEvento(
                UUID.randomUUID(), "admin", "TEST", "test", "1", Map.of(), "127.0.0.1"
        )).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("registrarEventoIndependiente sanitiza arreglos anidados y acota longitud máxima de username/IP")
    void independentAuditSanitizesNestedArraysAndTruncatesLongFields() {
        Map<String, Object> nested = Map.of(
                "eventos", java.util.List.of(
                        Map.of("newPassword", "SecretNew123!", "resetToken", "abc123", "codigo", "OK")
                )
        );

        auditoriaService.registrarEventoIndependiente(
                UUID.randomUUID(),
                "u".repeat(80),
                "LOGIN_FALLIDO",
                "autenticacion",
                "id-1",
                nested,
                "1".repeat(60)
        );

        ArgumentCaptor<AuditoriaIdentity> captor = ArgumentCaptor.forClass(AuditoriaIdentity.class);
        verify(auditoriaRepository).save(captor.capture());

        AuditoriaIdentity saved = captor.getValue();
        assertThat(saved.getNombreUsuarioOperacion()).hasSize(50);
        assertThat(saved.getDireccionIp()).hasSize(45);
        assertThat(saved.getDetalles())
                .contains("\"codigo\":\"OK\"")
                .doesNotContain("SecretNew123!")
                .doesNotContain("newPassword")
                .doesNotContain("resetToken");
    }
}
