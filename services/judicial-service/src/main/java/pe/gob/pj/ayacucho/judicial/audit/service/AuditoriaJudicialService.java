package pe.gob.pj.ayacucho.judicial.audit.service;

import pe.gob.pj.ayacucho.judicial.audit.domain.AuditoriaJudicial;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Servicio interno de auditoría judicial.
 * Registra cada operación sustantiva en la tabla 'auditoria_judicial' (append-only).
 * No almacena tokens, contraseñas ni datos sensibles (DNI se omite del detalle).
 */
@Service
public class AuditoriaJudicialService {

    private final AuditoriaJudicialRepository auditoriaRepository;

    public AuditoriaJudicialService(AuditoriaJudicialRepository auditoriaRepository) {
        this.auditoriaRepository = auditoriaRepository;
    }

    /**
     * Registra una acción de auditoría.
     *
     * @param idUsuario   UUID del usuario que realizó la operación (extraído del JWT sub)
     * @param accion      Código de acción (ej. "EXPEDIENTE_REGISTRADO", "DEPOSITO_CREADO")
     * @param entidad     Nombre de la entidad afectada (ej. "expediente", "deposito_judicial")
     * @param idEntidad   Identificador de la entidad afectada (como String)
     * @param detalle     JSON con detalles adicionales (sin datos sensibles)
     * @param direccionIp Dirección IP del cliente (puede ser null)
     */
    public void registrar(UUID idUsuario, String accion, String entidad,
                          String idEntidad, String detalle, String direccionIp) {
        AuditoriaJudicial registro = AuditoriaJudicial.builder()
            .idUsuario(idUsuario)
            .accion(accion)
            .entidad(entidad)
            .idEntidad(idEntidad)
            .fechaOperacion(Instant.now())
            .detalle(detalle)
            .direccionIp(direccionIp)
            .build();
        auditoriaRepository.save(registro);
    }
}
