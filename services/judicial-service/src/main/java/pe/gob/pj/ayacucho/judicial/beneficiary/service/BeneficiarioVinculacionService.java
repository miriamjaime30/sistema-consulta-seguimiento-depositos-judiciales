package pe.gob.pj.ayacucho.judicial.beneficiary.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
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
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioYaVinculadoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.EstadoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.IdentityServiceUnavailableException;
import pe.gob.pj.ayacucho.judicial.shared.exception.PostgresUniqueConflictDetector;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioDestinoInvalidoException;
import pe.gob.pj.ayacucho.judicial.shared.exception.UsuarioYaVinculadoException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Gestiona la vinculación segura 1:1 entre {@link Beneficiario} y una cuenta exclusiva de
 * {@code BENEFICIARIO} en {@code identity-service}.
 * <p>
 * La consulta HTTP hacia {@code identity-service} siempre se ejecuta ANTES de abrir la
 * transacción con {@code SELECT ... FOR UPDATE} para evitar retener bloqueos de fila ni
 * conexiones del pool durante I/O de red. La actualización de {@code beneficiario.id_usuario}
 * y la inserción append-only en {@code auditoria_judicial} son estrictamente atómicas.
 */
@Service
public class BeneficiarioVinculacionService {

    private static final Logger log = LoggerFactory.getLogger(BeneficiarioVinculacionService.class);

    private static final String ENTIDAD_BENEFICIARIO = "beneficiario";
    private static final String ACCION_VINCULADO = "BENEFICIARIO_USUARIO_VINCULADO";
    private static final String ACCION_CORREGIDO = "BENEFICIARIO_USUARIO_CORREGIDO";
    private static final String ACCION_DESVINCULADO = "BENEFICIARIO_USUARIO_DESVINCULADO";
    private static final String MOTIVO_INICIAL_DEFECTO = "Vinculación inicial de cuenta de beneficiario";

    private final BeneficiarioRepository beneficiarioRepository;
    private final IdentityUserClient identityUserClient;
    private final AuditoriaJudicialService auditoria;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;

    public BeneficiarioVinculacionService(
            BeneficiarioRepository beneficiarioRepository,
            IdentityUserClient identityUserClient,
            AuditoriaJudicialService auditoria,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper) {
        this.beneficiarioRepository = beneficiarioRepository;
        this.identityUserClient = identityUserClient;
        this.auditoria = auditoria;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Realiza la vinculación inicial de un beneficiario aún no vinculado con una cuenta activa
     * cuyo único rol sea {@code BENEFICIARIO}. Rechaza sobrescrituras si ya existe vínculo.
     */
    public BeneficiarioResponse vincularUsuario(
            Long idBeneficiario,
            VincularUsuarioBeneficiarioRequest request,
            UUID idActor,
            String bearerToken,
            String correlationId,
            String direccionIp) {
        Objects.requireNonNull(request, "La solicitud de vinculación es obligatoria");
        validarCuentaDestinoElegible(request.idUsuario(), idActor, bearerToken, correlationId);
        String motivoNormalizado = normalizarMotivoOpcional(request.motivo(), MOTIVO_INICIAL_DEFECTO);

        return transactionTemplate.execute(status -> {
            Beneficiario beneficiario = obtenerBeneficiarioConBloqueo(idBeneficiario);
            if (beneficiario.getIdUsuario() != null) {
                throw new BeneficiarioYaVinculadoException(
                        "El beneficiario ya se encuentra vinculado a una cuenta de usuario. "
                                + "Utilice el flujo auditado de corrección si corresponde.");
            }
            verificarCuentaNoVinculadaAOtro(idBeneficiario, request.idUsuario());

            beneficiario.setIdUsuario(request.idUsuario());
            Beneficiario actualizado = guardarDetectandoConflictoUnicidad(beneficiario);

            String detalleJson = serializarDetalleAuditoria(
                    "VINCULACION_INICIAL", null, request.idUsuario(), motivoNormalizado);
            auditoria.registrar(
                    idActor,
                    ACCION_VINCULADO,
                    ENTIDAD_BENEFICIARIO,
                    String.valueOf(actualizado.getIdBeneficiario()),
                    detalleJson,
                    direccionIp);

            log.info("Vinculación inicial completada para beneficiario id={} hacia idUsuario={} por actor={}",
                    actualizado.getIdBeneficiario(), request.idUsuario(), idActor);
            return BeneficiarioResponse.from(actualizado);
        });
    }

    /**
     * Corrige explícitamente la cuenta de usuario vinculada a un beneficiario validando la
     * precondición {@code idUsuarioActualEsperado}, elegibilidad del nuevo destino y motivo.
     */
    public BeneficiarioResponse corregirVinculacion(
            Long idBeneficiario,
            CorregirVinculacionUsuarioRequest request,
            UUID idActor,
            String bearerToken,
            String correlationId,
            String direccionIp) {
        Objects.requireNonNull(request, "La solicitud de corrección es obligatoria");
        if (request.idUsuarioActualEsperado().equals(request.idUsuarioNuevo())) {
            throw new IllegalArgumentException(
                    "La nueva cuenta de usuario debe ser distinta a la cuenta vinculada actualmente.");
        }
        validarCuentaDestinoElegible(request.idUsuarioNuevo(), idActor, bearerToken, correlationId);
        String motivoNormalizado = normalizarMotivoObligatorio(request.motivo());

        return transactionTemplate.execute(status -> {
            Beneficiario beneficiario = obtenerBeneficiarioConBloqueo(idBeneficiario);
            UUID idUsuarioAnterior = exigirVinculoActualEsperado(
                    beneficiario, request.idUsuarioActualEsperado(),
                    "El beneficiario no tiene ninguna cuenta vinculada; utilice la vinculación inicial.");
            verificarCuentaNoVinculadaAOtro(idBeneficiario, request.idUsuarioNuevo());

            beneficiario.setIdUsuario(request.idUsuarioNuevo());
            Beneficiario actualizado = guardarDetectandoConflictoUnicidad(beneficiario);

            String detalleJson = serializarDetalleAuditoria(
                    "CORRECCION_VINCULACION", idUsuarioAnterior, request.idUsuarioNuevo(), motivoNormalizado);
            auditoria.registrar(
                    idActor,
                    ACCION_CORREGIDO,
                    ENTIDAD_BENEFICIARIO,
                    String.valueOf(actualizado.getIdBeneficiario()),
                    detalleJson,
                    direccionIp);

            log.info("Corrección de vinculación aplicada para beneficiario id={}: idUsuarioAnterior={} -> idUsuarioNuevo={} por actor={}",
                    actualizado.getIdBeneficiario(), idUsuarioAnterior, request.idUsuarioNuevo(), idActor);
            return BeneficiarioResponse.from(actualizado);
        });
    }

    /**
     * Desvincula explícitamente la cuenta de usuario asociada a un beneficiario sin depender de que
     * la cuenta previa siga activa en {@code identity-service}.
     */
    public BeneficiarioResponse desvincularUsuario(
            Long idBeneficiario,
            DesvincularUsuarioBeneficiarioRequest request,
            UUID idActor,
            String direccionIp) {
        Objects.requireNonNull(request, "La solicitud de desvinculación es obligatoria");
        String motivoNormalizado = normalizarMotivoObligatorio(request.motivo());

        return transactionTemplate.execute(status -> {
            Beneficiario beneficiario = obtenerBeneficiarioConBloqueo(idBeneficiario);
            UUID idUsuarioAnterior = exigirVinculoActualEsperado(
                    beneficiario, request.idUsuarioActualEsperado(),
                    "El beneficiario no tiene una cuenta de usuario vinculada.");

            beneficiario.setIdUsuario(null);
            Beneficiario actualizado = beneficiarioRepository.saveAndFlush(beneficiario);

            String detalleJson = serializarDetalleAuditoria(
                    "DESVINCULACION", idUsuarioAnterior, null, motivoNormalizado);
            auditoria.registrar(
                    idActor,
                    ACCION_DESVINCULADO,
                    ENTIDAD_BENEFICIARIO,
                    String.valueOf(actualizado.getIdBeneficiario()),
                    detalleJson,
                    direccionIp);

            log.info("Desvinculación aplicada para beneficiario id={} (idUsuarioAnterior={}) por actor={}",
                    actualizado.getIdBeneficiario(), idUsuarioAnterior, idActor);
            return BeneficiarioResponse.from(actualizado);
        });
    }

    private void validarCuentaDestinoElegible(
            UUID idUsuarioDestino,
            UUID idActor,
            String bearerToken,
            String correlationId) {
        if (idActor != null && idActor.equals(idUsuarioDestino)) {
            throw new UsuarioDestinoInvalidoException(
                    "No puede vincular un beneficiario con su propia cuenta institucional.");
        }

        BeneficiaryEligibilityDto eligibility = identityUserClient.getBeneficiaryEligibility(
                idUsuarioDestino, bearerToken, correlationId);

        if (eligibility == null) {
            throw new IdentityServiceUnavailableException(
                    "Identity Service no devolvió información de elegibilidad para la cuenta destino.");
        }
        if (!eligibility.activo()) {
            throw new UsuarioDestinoInvalidoException(
                    "La cuenta de usuario destino se encuentra inactiva.");
        }
        if (!eligibility.tieneRolBeneficiario()) {
            throw new UsuarioDestinoInvalidoException(
                    "La cuenta de usuario destino no posee el rol BENEFICIARIO.");
        }
        if (!eligibility.soloRolBeneficiario()) {
            throw new UsuarioDestinoInvalidoException(
                    "La cuenta de usuario destino combina otros roles incompatibles; solo se permiten cuentas exclusivas de BENEFICIARIO.");
        }
    }

    private Beneficiario obtenerBeneficiarioConBloqueo(Long idBeneficiario) {
        return beneficiarioRepository.findByIdWithLock(idBeneficiario)
                .orElseThrow(() -> new BeneficiarioNotFoundException(idBeneficiario));
    }

    private UUID exigirVinculoActualEsperado(
            Beneficiario beneficiario,
            UUID idUsuarioActualEsperado,
            String mensajeSinVinculo) {
        UUID actual = beneficiario.getIdUsuario();
        if (actual == null) {
            throw new EstadoInvalidoException(mensajeSinVinculo);
        }
        if (!actual.equals(idUsuarioActualEsperado)) {
            throw new BeneficiarioYaVinculadoException(
                    "La cuenta vinculada actual no coincide con idUsuarioActualEsperado.");
        }
        return actual;
    }

    private void verificarCuentaNoVinculadaAOtro(Long idBeneficiario, UUID idUsuarioDestino) {
        beneficiarioRepository.findByIdUsuario(idUsuarioDestino).ifPresent(otro -> {
            if (!otro.getIdBeneficiario().equals(idBeneficiario)) {
                throw new UsuarioYaVinculadoException(
                        "La cuenta de usuario indicada ya se encuentra vinculada a otro beneficiario.");
            }
        });
    }

    private Beneficiario guardarDetectandoConflictoUnicidad(Beneficiario beneficiario) {
        try {
            return beneficiarioRepository.saveAndFlush(beneficiario);
        } catch (DataIntegrityViolationException ex) {
            if (PostgresUniqueConflictDetector.isBeneficiarioUsuarioUniqueViolation(ex)) {
                throw new UsuarioYaVinculadoException(
                        "La cuenta de usuario indicada ya se encuentra vinculada a otro beneficiario.");
            }
            throw ex;
        }
    }

    private String normalizarMotivoOpcional(String motivo, String defecto) {
        if (motivo == null || motivo.isBlank()) {
            return defecto;
        }
        return motivo.trim();
    }

    private String normalizarMotivoObligatorio(String motivo) {
        if (motivo == null || motivo.isBlank()) {
            throw new IllegalArgumentException("El motivo de la operación es obligatorio.");
        }
        return motivo.trim();
    }

    private String serializarDetalleAuditoria(
            String operacion,
            UUID idUsuarioAnterior,
            UUID idUsuarioNuevo,
            String motivo) {
        Map<String, Object> detalle = new LinkedHashMap<>();
        detalle.put("operacion", operacion);
        detalle.put("idUsuarioAnterior", idUsuarioAnterior != null ? idUsuarioAnterior.toString() : null);
        detalle.put("idUsuarioNuevo", idUsuarioNuevo != null ? idUsuarioNuevo.toString() : null);
        detalle.put("motivo", motivo);
        try {
            return objectMapper.writeValueAsString(detalle);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No fue posible serializar el detalle de auditoría judicial", ex);
        }
    }
}
