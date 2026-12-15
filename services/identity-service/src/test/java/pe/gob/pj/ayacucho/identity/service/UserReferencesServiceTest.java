package pe.gob.pj.ayacucho.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import pe.gob.pj.ayacucho.identity.domain.Rol;
import pe.gob.pj.ayacucho.identity.domain.Usuario;
import pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse;
import pe.gob.pj.ayacucho.identity.repository.RefreshTokenRepository;
import pe.gob.pj.ayacucho.identity.repository.RolRepository;
import pe.gob.pj.ayacucho.identity.repository.UsuarioRepository;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** TASK-UX-03 (H): referencias legibles de actores internos para la trazabilidad judicial. */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserService.getUserReferences (TASK-UX-03)")
class UserReferencesServiceTest {

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private RolRepository rolRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuditoriaIdentityService auditoriaIdentityService;

    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new UserServiceImpl(usuarioRepository, rolRepository, refreshTokenRepository, passwordEncoder,
                auditoriaIdentityService);
    }

    private static Usuario usuario(String nombres, String apellidos, String username, String... roles) {
        Usuario u = new Usuario(nombres, apellidos, username, username + "@example.test", "hash");
        u.setIdUsuario(UUID.randomUUID());
        for (String r : roles) {
            u.addRol(new Rol(r, r));
        }
        return u;
    }

    @Test
    @DisplayName("TASK-UX-03C (D3): devuelve solo el nombre completo del personal interno, sin usuario, correo ni roles")
    void personalInterno() {
        Usuario registrador = usuario("Rosa", "Quispe Huamán", "rquispe", "PERSONAL_JUDICIAL");
        Usuario validador = usuario("Luis", "Pérez", "lperez", "PERSONAL_VALIDADOR", "BENEFICIARIO");
        when(usuarioRepository.findAllById(any())).thenReturn(List.of(registrador, validador));

        List<UserReferenceResponse> refs = service.getUserReferences(
                List.of(registrador.getIdUsuario(), validador.getIdUsuario()));

        assertThat(refs).containsExactlyInAnyOrder(
                new UserReferenceResponse(registrador.getIdUsuario(), "Rosa Quispe Huamán"),
                new UserReferenceResponse(validador.getIdUsuario(), "Luis Pérez"));
        assertThat(refs).extracting(UserReferenceResponse::nombreCompleto)
                .noneMatch(n -> n.contains("rquispe") || n.contains("lperez"));
    }

    @Test
    @DisplayName("TASK-UX-03C (D3): sin nombre registrado no recurre al nombre de usuario")
    void sinNombreNoUsaUsername() {
        Usuario sinNombre = usuario("  ", null, "operador.sin.nombre", "PERSONAL_JUDICIAL");
        when(usuarioRepository.findAllById(any())).thenReturn(List.of(sinNombre));

        assertThat(service.getUserReferences(List.of(sinNombre.getIdUsuario())))
                .containsExactly(new UserReferenceResponse(sinNombre.getIdUsuario(), null));
    }

    @Test
    @DisplayName("no revela cuentas que solo tienen el rol BENEFICIARIO")
    void excluyeBeneficiarios() {
        Usuario beneficiario = usuario("Ana", "Rojas", "arojas", "BENEFICIARIO");
        when(usuarioRepository.findAllById(any())).thenReturn(List.of(beneficiario));

        assertThat(service.getUserReferences(List.of(beneficiario.getIdUsuario()))).isEmpty();
    }

    @Test
    @DisplayName("una lista vacía no consulta la base de datos")
    void listaVacia() {
        assertThat(service.getUserReferences(List.of())).isEmpty();
        verifyNoInteractions(usuarioRepository);
    }
}
