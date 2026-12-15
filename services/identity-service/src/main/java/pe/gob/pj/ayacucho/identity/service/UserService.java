package pe.gob.pj.ayacucho.identity.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import pe.gob.pj.ayacucho.identity.dto.user.AssignRolesRequest;
import pe.gob.pj.ayacucho.identity.dto.user.BeneficiaryEligibilityResponse;
import pe.gob.pj.ayacucho.identity.dto.user.CreateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UpdateUserStatusRequest;
import pe.gob.pj.ayacucho.identity.dto.user.UserResponse;
import pe.gob.pj.ayacucho.identity.security.UserPrincipal;

import java.util.UUID;

/**
 * Servicio de negocio para la gestión de usuarios internos y asignación de roles (TASK-ID-15, RF-04, RF-05).
 */
public interface UserService {

    UserResponse createUser(CreateUserRequest request, UserPrincipal currentUser, String ipAddress);

    Page<UserResponse> listUsers(Pageable pageable);

    UserResponse getUserById(UUID id);

    BeneficiaryEligibilityResponse getBeneficiaryEligibility(UUID id);

    /**
     * TASK-UX-03 (H): referencias legibles (usuario y nombre) de usuarios internos para mostrar quién actuó en la
     * trazabilidad judicial. Omite identificadores inexistentes y cuentas que solo tienen el rol BENEFICIARIO.
     */
    java.util.List<pe.gob.pj.ayacucho.identity.dto.user.UserReferenceResponse> getUserReferences(
            java.util.Collection<UUID> ids);

    UserResponse updateUser(UUID id, UpdateUserRequest request, UserPrincipal currentUser, String ipAddress);

    UserResponse updateUserStatus(UUID id, UpdateUserStatusRequest request, UserPrincipal currentUser, String ipAddress);

    UserResponse assignRoles(UUID id, AssignRolesRequest request, UserPrincipal currentUser, String ipAddress);
}
