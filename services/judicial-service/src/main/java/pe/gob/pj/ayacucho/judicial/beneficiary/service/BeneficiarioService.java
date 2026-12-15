package pe.gob.pj.ayacucho.judicial.beneficiary.service;

import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioBusquedaResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.BeneficiarioResponse;
import pe.gob.pj.ayacucho.judicial.beneficiary.dto.RegistrarBeneficiarioRequest;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.BeneficiarioNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * CU-02: Gestión de beneficiarios judiciales.
 * Restricción crítica: solo accesible por personal judicial autorizado.
 * No expone endpoints públicos ni usa rol BENEFICIARIO.
 * No registra DNI en logs ni en detalles de auditoría.
 */
@Service
@Transactional(readOnly = true)
public class BeneficiarioService {

    private static final Logger log = LoggerFactory.getLogger(BeneficiarioService.class);
    private static final Pattern IDENTIFICADOR_DNI = Pattern.compile("^\\d{8}$");

    private final BeneficiarioRepository beneficiarioRepository;
    private final AuditoriaJudicialService auditoria;

    public BeneficiarioService(BeneficiarioRepository beneficiarioRepository,
                               AuditoriaJudicialService auditoria) {
        this.beneficiarioRepository = beneficiarioRepository;
        this.auditoria = auditoria;
    }

    /**
     * Registra un nuevo beneficiario judicial.
     * El DNI es único; duplicados se detectan antes del commit.
     * El DNI no se registra en logs ni en auditoría.
     */
    @Transactional
    public BeneficiarioResponse registrar(RegistrarBeneficiarioRequest req,
                                          UUID idUsuario, String direccionIp) {
        // TASK-UX-03C (D4): la dirección (opcional) cumple la misma regla de texto que el formulario.
        pe.gob.pj.ayacucho.judicial.shared.validation.ValidacionTextoJudicial
            .exigirTextoInstitucionalOpcional("direccion", req.direccion());

        // Verificar unicidad de DNI sin loguearlo
        if (beneficiarioRepository.findByDni(req.dni()).isPresent()) {
            throw new DataIntegrityViolationException("Ya existe un beneficiario registrado con ese DNI");
        }

        Beneficiario beneficiario = Beneficiario.builder()
            .dni(req.dni())
            .nombres(req.nombres().trim())
            .apellidos(req.apellidos().trim())
            .telefono(req.telefono())
            .correo(req.correo())
            .direccion(req.direccion())
            .build();

        Beneficiario guardado = beneficiarioRepository.save(beneficiario);
        log.debug("Beneficiario registrado con id={}", guardado.getIdBeneficiario());

        // Auditoría sin DNI en detalle
        auditoria.registrar(idUsuario, "BENEFICIARIO_REGISTRADO", "beneficiario",
            String.valueOf(guardado.getIdBeneficiario()),
            "{\"nombres\":\"" + guardado.getNombres() + " " + guardado.getApellidos() + "\"}",
            direccionIp);

        return BeneficiarioResponse.from(guardado);
    }

    /**
     * Busca un beneficiario por su ID interno.
     */
    public BeneficiarioResponse buscarPorId(Long idBeneficiario) {
        return beneficiarioRepository.findById(idBeneficiario)
            .map(BeneficiarioResponse::from)
            .orElseThrow(() -> new BeneficiarioNotFoundException(idBeneficiario));
    }

    /**
     * Busca un beneficiario por su DNI (8 dígitos) sin registrar el DNI en logs ni excepciones.
     * El esquema V13 solo admite DNI de 8 caracteres, por lo que no hay tipos de identidad que filtrar.
     */
    public BeneficiarioBusquedaResponse buscarPorDni(String dni) {
        String normalized = dni != null ? dni.trim() : "";
        if (!IDENTIFICADOR_DNI.matcher(normalized).matches()) {
            throw new IllegalArgumentException("El DNI debe tener exactamente 8 dígitos numéricos");
        }
        return beneficiarioRepository.findByDni(normalized)
            .map(BeneficiarioBusquedaResponse::from)
            .orElseThrow(() -> new BeneficiarioNotFoundException("DNI", normalized));
    }
}
