package pe.gob.pj.ayacucho.judicial.expediente.service;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import pe.gob.pj.ayacucho.judicial.config.CacheConfig;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.domain.ExpedienteValidator;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteEventPayload;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.dto.RegistrarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.exception.ExpedienteNotFoundException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.util.Objects;
import java.util.UUID;

/**
 * CU-01: Gestión de expedientes judiciales.
 * Registra y actualiza expedientes, valida formato y unicidad,
 * y emite transaccionalmente eventos Outbox V2 para proyecciones externas (ECST).
 *
 * <p>TASK-JUD-06-B: Emisión transaccional de EXPEDIENTE_REGISTRADO (v=1) y
 * EXPEDIENTE_ACTUALIZADO (v>=2) en la misma transacción física de base de datos.
 */
@Service
@Transactional(readOnly = true)
public class ExpedienteService {

    public static final String AGREGADO_TIPO = "expediente";
    public static final String EVENTO_EXPEDIENTE_REGISTRADO = "EXPEDIENTE_REGISTRADO";
    public static final String EVENTO_EXPEDIENTE_ACTUALIZADO = "EXPEDIENTE_ACTUALIZADO";

    private final ExpedienteRepository expedienteRepository;
    private final AuditoriaJudicialService auditoria;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;

    public ExpedienteService(ExpedienteRepository expedienteRepository,
                             AuditoriaJudicialService auditoria,
                             OutboxService outboxService,
                             ObjectMapper objectMapper) {
        this.expedienteRepository = expedienteRepository;
        this.auditoria = auditoria;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper;
    }

    /**
     * Registra un nuevo expediente judicial y emite transaccionalmente
     * el evento Outbox V2 'EXPEDIENTE_REGISTRADO' con aggregateVersion = 1.
     */
    @Transactional
    public ExpedienteResponse registrar(RegistrarExpedienteRequest req,
                                        UUID idUsuario, String direccionIp) {
        // 1. Construir entidad provisional para validar coherencia
        // TASK-UX-03 (G): número y códigos se normalizan a la forma canónica (mayúsculas) antes de validar y de
        // comprobar la unicidad, para que «00999-2026-0-0501-jr-ci-01» no se registre como un expediente distinto.
        Expediente exp = Expediente.builder()
            .numeroExpediente(ExpedienteValidator.normalizar(req.numeroExpediente()))
            .anio(req.anio())
            .codigoDistritoJudicial(ExpedienteValidator.normalizar(req.codigoDistritoJudicial()))
            .tipoOrgano(ExpedienteValidator.normalizar(req.tipoOrgano()))
            .especialidad(ExpedienteValidator.normalizar(req.especialidad()))
            .numeroJuzgado(req.numeroJuzgado().trim())
            .estado("EN_TRAMITE")
            .materia(req.materia())
            .juez(req.juez())
            .secretario(req.secretario())
            .versionAgregado(1L)
            .build();

        // 2. Validar formato y coherencia del número de expediente
        ExpedienteValidator.validarCoherencia(exp);

        // 3. Verificar unicidad antes de persistir
        if (expedienteRepository.findByNumeroExpediente(exp.getNumeroExpediente()).isPresent()) {
            throw new DataIntegrityViolationException(
                "Ya existe un expediente con el número: " + exp.getNumeroExpediente());
        }

        // 4. Persistir expediente (Hibernate inicializa version_control en 0)
        Expediente guardado = expedienteRepository.save(exp);

        // 5. Registrar auditoría interna
        auditoria.registrar(idUsuario, EVENTO_EXPEDIENTE_REGISTRADO, AGREGADO_TIPO,
            String.valueOf(guardado.getIdExpediente()),
            "{\"numero\":\"" + guardado.getNumeroExpediente() + "\"}",
            direccionIp);

        // 6. Emisión transaccional de evento Outbox V2 (aggregateVersion = 1)
        emitirEventoOutboxV2(EVENTO_EXPEDIENTE_REGISTRADO, guardado);

        return ExpedienteResponse.from(guardado);
    }

    /**
     * Actualiza un expediente judicial existente.
     * Solo las modificaciones sustantivas incrementan version_agregado y emiten
     * el evento Outbox V2 'EXPEDIENTE_ACTUALIZADO'.
     *
     * Si no hay cambios efectivos (NO-OP), retorna el estado actual sin modificar versión
     * ni emitir evento alguno.
     */
    @Transactional
    @Caching(evict = {
        @CacheEvict(cacheNames = CacheConfig.CACHE_EXPEDIENTE_POR_ID, key = "#idExpediente"),
        // El número no cambia, pero la caché por número se indexa por el texto consultado (exacto o
        // canónico), así que se vacía entera: es pequeña y las actualizaciones son poco frecuentes.
        @CacheEvict(cacheNames = CacheConfig.CACHE_EXPEDIENTE_POR_NUMERO, allEntries = true)
    })
    public ExpedienteResponse actualizar(Long idExpediente, ActualizarExpedienteRequest req,
                                         UUID idUsuario, String direccionIp) {
        Expediente exp = expedienteRepository.findById(idExpediente)
            .orElseThrow(() -> new ExpedienteNotFoundException(idExpediente));

        // Evaluar cambios sustantivos permitidos por el dominio
        boolean huboCambio = false;

        if (req.estado() != null && !req.estado().isBlank()) {
            String nuevoEstado = req.estado().trim();
            if (!nuevoEstado.equals(exp.getEstado())) {
                exp.setEstado(nuevoEstado);
                huboCambio = true;
            }
        }

        if (req.materia() != null) {
            String nuevaMateria = req.materia().trim();
            if (!Objects.equals(nuevaMateria, exp.getMateria())) {
                exp.setMateria(nuevaMateria);
                huboCambio = true;
            }
        }

        if (req.juez() != null) {
            String nuevoJuez = req.juez().trim();
            if (!Objects.equals(nuevoJuez, exp.getJuez())) {
                exp.setJuez(nuevoJuez);
                huboCambio = true;
            }
        }

        if (req.secretario() != null) {
            String nuevoSec = req.secretario().trim();
            if (!Objects.equals(nuevoSec, exp.getSecretario())) {
                exp.setSecretario(nuevoSec);
                huboCambio = true;
            }
        }

        // NO-OP: Actualización sin cambios no incrementa versión ni emite evento
        if (!huboCambio) {
            return ExpedienteResponse.from(exp);
        }

        // 1. Incrementar versión monotónica de dominio del agregado
        exp.incrementarVersionAgregado();

        // 2. Persistir (Hibernate verifica y actualiza version_control mediante @Version)
        Expediente guardado = expedienteRepository.save(exp);

        // 3. Registrar auditoría interna
        auditoria.registrar(idUsuario, EVENTO_EXPEDIENTE_ACTUALIZADO, AGREGADO_TIPO,
            String.valueOf(guardado.getIdExpediente()),
            "{\"versionAgregado\":" + guardado.getVersionAgregado() + "}",
            direccionIp);

        // 4. Emisión transaccional de evento Outbox V2 con la nueva versión
        emitirEventoOutboxV2(EVENTO_EXPEDIENTE_ACTUALIZADO, guardado);

        return ExpedienteResponse.from(guardado);
    }

    /**
     * Busca un expediente por su ID interno (Cache-Aside: Redis primero, PostgreSQL si no está).
     */
    @Cacheable(cacheNames = CacheConfig.CACHE_EXPEDIENTE_POR_ID, key = "#idExpediente")
    public ExpedienteResponse buscarPorId(Long idExpediente) {
        return expedienteRepository.findById(idExpediente)
            .map(ExpedienteResponse::from)
            .orElseThrow(() -> new ExpedienteNotFoundException(idExpediente));
    }

    /**
     * Busca un expediente por su número oficial.
     */
    @Cacheable(cacheNames = CacheConfig.CACHE_EXPEDIENTE_POR_NUMERO, key = "#numeroExpediente.trim()",
               condition = "#numeroExpediente != null")
    public ExpedienteResponse buscarPorNumero(String numeroExpediente) {
        // TASK-UX-03 (A): se busca primero el valor exacto (compatibilidad con registros existentes) y, si no hay
        // coincidencia, su forma canónica en mayúsculas.
        String exacto = numeroExpediente == null ? null : numeroExpediente.trim();
        String canonico = ExpedienteValidator.normalizar(numeroExpediente);
        return expedienteRepository.findByNumeroExpediente(exacto)
            .or(() -> canonico != null && !canonico.equals(exacto)
                ? expedienteRepository.findByNumeroExpediente(canonico)
                : java.util.Optional.empty())
            .map(ExpedienteResponse::from)
            .orElseThrow(() -> new ExpedienteNotFoundException(numeroExpediente));
    }

    private void emitirEventoOutboxV2(String tipoEvento, Expediente expediente) {
        ExpedienteEventPayload payloadDto = ExpedienteEventPayload.from(expediente);
        String payloadJson;
        try {
            payloadJson = objectMapper.writeValueAsString(payloadDto);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Error al serializar payload de evento " + tipoEvento, e);
        }

        outboxService.registrarEventoV2(
            tipoEvento,
            AGREGADO_TIPO,
            String.valueOf(expediente.getIdExpediente()),
            payloadJson,
            null, // Se autogenera correlationId si es null
            expediente.getVersionAgregado(),
            OutboxEvent.EVENT_VERSION_V2
        );
    }
}
