package pe.gob.pj.ayacucho.identity.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.identity.domain.AuditoriaIdentity;
import pe.gob.pj.ayacucho.identity.dto.audit.AuditEventResponse;
import pe.gob.pj.ayacucho.identity.repository.AuditoriaIdentityRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Implementación de {@link AuditQueryService} para consulta administrativa de auditoría (RF-40).
 * <p>
 * Controles aplicados:
 * <ul>
 *   <li>Paginación obligatoria acotada a un máximo estricto de 100 registros por página.</li>
 *   <li>Lista blanca de campos ordenables para evitar errores internos por ordenamientos arbitrarios.</li>
 *   <li>Validación temporal estricta ({@code from <= until}).</li>
 *   <li>Sanitización defensiva de {@code detalles} antes de devolver cada DTO.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class AuditQueryServiceImpl implements AuditQueryService {

    static final int MAX_PAGE_SIZE = 100;
    static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "fechaOperacion",
            "operacion",
            "entidad",
            "idAuditoria"
    );

    private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "fechaOperacion", "idAuditoria");

    private final AuditoriaIdentityRepository auditoriaRepository;
    private final ObjectMapper objectMapper;

    public AuditQueryServiceImpl(
            AuditoriaIdentityRepository auditoriaRepository,
            ObjectMapper objectMapper) {
        this.auditoriaRepository = Objects.requireNonNull(auditoriaRepository, "auditoriaRepository no puede ser nulo");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper no puede ser nulo");
    }

    @Override
    public Page<AuditEventResponse> searchAuditEvents(
            UUID usuarioId,
            String username,
            String operacion,
            String entidad,
            Instant from,
            Instant until,
            Pageable pageable) {
        if (from != null && until != null && from.isAfter(until)) {
            throw new IllegalArgumentException("El parámetro 'from' no puede ser posterior a 'until'.");
        }
        if (pageable == null || pageable.isUnpaged()) {
            throw new IllegalArgumentException("La paginación es obligatoria para consultar eventos de auditoría.");
        }
        if (pageable.getPageNumber() < 0) {
            throw new IllegalArgumentException("El número de página no puede ser negativo.");
        }
        if (pageable.getPageSize() < 1 || pageable.getPageSize() > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("El tamaño de página debe estar entre 1 y " + MAX_PAGE_SIZE + ".");
        }

        Sort validatedSort = validateAndResolveSort(pageable.getSort());
        Pageable safePageable = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), validatedSort);

        Specification<AuditoriaIdentity> spec = buildSpecification(usuarioId, username, operacion, entidad, from, until);
        return auditoriaRepository.findAll(spec, safePageable).map(this::mapToResponse);
    }

    private Sort validateAndResolveSort(Sort requestedSort) {
        if (requestedSort == null || requestedSort.isUnsorted()) {
            return DEFAULT_SORT;
        }
        List<Sort.Order> validatedOrders = new ArrayList<>();
        for (Sort.Order order : requestedSort) {
            String property = order.getProperty();
            if (!ALLOWED_SORT_FIELDS.contains(property)) {
                throw new IllegalArgumentException(
                        "Campo de ordenamiento no permitido: '" + property + "'. Permitidos: " + ALLOWED_SORT_FIELDS);
            }
            validatedOrders.add(new Sort.Order(order.getDirection(), property));
        }
        return Sort.by(validatedOrders);
    }

    private Specification<AuditoriaIdentity> buildSpecification(
            UUID usuarioId,
            String username,
            String operacion,
            String entidad,
            Instant from,
            Instant until) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (usuarioId != null) {
                Predicate byActor = cb.equal(root.get("idUsuarioOperacion"), usuarioId);
                Predicate byTargetUser = cb.and(
                        cb.equal(cb.lower(root.get("entidad")), "usuario"),
                        cb.equal(root.get("idEntidad"), usuarioId.toString())
                );
                predicates.add(cb.or(byActor, byTargetUser));
            }

            if (username != null && !username.trim().isEmpty()) {
                String escaped = escapeLike(username.trim().toLowerCase(Locale.ROOT));
                predicates.add(cb.like(
                        cb.lower(root.get("nombreUsuarioOperacion")),
                        "%" + escaped + "%",
                        '\\'
                ));
            }

            if (operacion != null && !operacion.trim().isEmpty()) {
                predicates.add(cb.equal(
                        cb.upper(root.get("operacion")),
                        operacion.trim().toUpperCase(Locale.ROOT)
                ));
            }

            if (entidad != null && !entidad.trim().isEmpty()) {
                predicates.add(cb.equal(
                        cb.lower(root.get("entidad")),
                        entidad.trim().toLowerCase(Locale.ROOT)
                ));
            }

            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("fechaOperacion"), from));
            }

            if (until != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("fechaOperacion"), until));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private AuditEventResponse mapToResponse(AuditoriaIdentity entity) {
        return new AuditEventResponse(
                entity.getIdAuditoria(),
                entity.getIdUsuarioOperacion(),
                entity.getNombreUsuarioOperacion(),
                entity.getOperacion(),
                entity.getEntidad(),
                entity.getIdEntidad(),
                AuditJsonSanitizer.parseAndSanitize(objectMapper, entity.getDetalles()),
                entity.getDireccionIp(),
                entity.getFechaOperacion()
        );
    }
}
