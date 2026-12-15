package pe.gob.pj.ayacucho.identity.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import pe.gob.pj.ayacucho.identity.dto.user.AssignRolesRequest;
import pe.gob.pj.ayacucho.identity.dto.user.BeneficiaryEligibilityResponse;
import pe.gob.pj.ayacucho.identity.dto.user.CreateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserStatusRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UserResponse;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;
import pe.gob.pj.ayacucho.identity.service.UserService;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;

/**
 * Controlador REST para la administración de usuarios internos y asignación de roles (TASK-ID-15, RF-04, RF-05).
 * <p>
 * Protegido mediante control de acceso basado en roles y permisos (RBAC):
 * <ul>
 *   <li>Crear usuarios: {@code USUARIO_CREAR} o {@code ROLE_ADMINISTRADOR}</li>
 *   <li>Consultar usuarios: {@code ROLE_ADMINISTRADOR}</li>
 *   <li>Modificar datos o estado: {@code USUARIO_MODIFICAR} o {@code ROLE_ADMINISTRADOR}</li>
 *   <li>Asignar roles: {@code ROLE_ADMINISTRADOR}</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = Objects.requireNonNull(userService, "userService no puede ser nulo");
    }

    @PostMapping
    @PreAuthorize("hasAuthority('USUARIO_CREAR') or hasRole('ADMINISTRADOR')")
    public ResponseEntity<UserResponse> createUser(
            @Valid @RequestBody CreateUserRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        UserResponse response = userService.createUser(request, principal, clientIp);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.idUsuario())
                .toUri();

        return ResponseEntity.created(location).body(response);
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<Page<UserResponse>> listUsers(
            @PageableDefault(size = 20) Pageable pageable) {
        Page<UserResponse> page = userService.listUsers(pageable);
        return ResponseEntity.ok(page);
    }

    /**
     * TASK-UX-03 (H): GET /api/v1/users/referencias?ids={uuid},{uuid} — referencias legibles (solo el nombre para
     * mostrar; TASK-UX-03C (D3): sin nombre de usuario) de los actores de la trazabilidad judicial. Disponible para
     * el personal judicial que consulta esa trazabilidad; admite hasta {@value #MAX_REFERENCIAS} identificadores
     * por consulta y nunca revela cuentas que solo son de beneficiario.
     */
    @GetMapping("/referencias")
    @PreAuthorize("hasAnyAuthority('DEPOSITO_REGISTRAR', 'DEPOSITO_VALIDAR', 'ASOCIACION_CONSULTAR', "
            + "'ASOCIACION_REVOCAR_SOLICITAR', 'ASOCIACION_REVOCAR_VALIDAR', 'EXPEDIENTE_CONSULTAR')")
    public ResponseEntity<java.util.List<pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse>> getUserReferences(
            @org.springframework.web.bind.annotation.RequestParam("ids") java.util.List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_REFERENCIAS) {
            throw new IllegalArgumentException(
                    "Indique entre 1 y " + MAX_REFERENCIAS + " identificadores de usuario");
        }
        return ResponseEntity.ok(userService.getUserReferences(ids));
    }

    static final int MAX_REFERENCIAS = 50;

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<UserResponse> getUserById(@PathVariable UUID id) {
        UserResponse response = userService.getUserById(id);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}/beneficiary-eligibility")
    @PreAuthorize("hasAuthority('BENEFICIARIO_VINCULAR_USUARIO')")
    public ResponseEntity<BeneficiaryEligibilityResponse> getBeneficiaryEligibility(@PathVariable UUID id) {
        BeneficiaryEligibilityResponse response = userService.getBeneficiaryEligibility(id);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('USUARIO_MODIFICAR') or hasRole('ADMINISTRADOR')")
    public ResponseEntity<UserResponse> updateUser(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        UserResponse response = userService.updateUser(id, request, principal, clientIp);
        return ResponseEntity.ok(response);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAuthority('USUARIO_MODIFICAR') or hasRole('ADMINISTRADOR')")
    public ResponseEntity<UserResponse> updateUserStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateUserStatusRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        UserResponse response = userService.updateUserStatus(id, request, principal, clientIp);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/roles")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<UserResponse> assignRoles(
            @PathVariable UUID id,
            @Valid @RequestBody AssignRolesRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest) {
        String clientIp = extractClientIp(httpRequest);
        UserResponse response = userService.assignRoles(id, request, principal, clientIp);
        return ResponseEntity.ok(response);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null || request.getRemoteAddr() == null) {
            return null;
        }
        String ip = request.getRemoteAddr().trim();
        return ip.isEmpty() ? null : ip;
    }
}
