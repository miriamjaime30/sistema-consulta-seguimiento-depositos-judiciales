package pe.gob.pj.ayacucho.judicial.change_request.dto;

import java.util.List;

/**
 * DTO genérico de respuesta paginada para endpoints que exponen colecciones navegables.
 * Encapsula los metadatos de Spring Data Page&lt;T&gt; sin exponer directamente PageImpl.
 *
 * <p>Campos:
 * <ul>
 *   <li>{@code content} — elementos de la página actual.</li>
 *   <li>{@code page} — índice 0-based de la página actual.</li>
 *   <li>{@code size} — tamaño solicitado de la página.</li>
 *   <li>{@code totalElements} — total de registros que cumplen el filtro.</li>
 *   <li>{@code totalPages} — número total de páginas.</li>
 *   <li>{@code first} — {@code true} si es la primera página.</li>
 *   <li>{@code last} — {@code true} si es la última página.</li>
 * </ul>
 */
public record PageResponse<T>(
    List<T> content,
    int page,
    int size,
    long totalElements,
    int totalPages,
    boolean first,
    boolean last
) {
    /**
     * Construye un {@code PageResponse<T>} a partir de un {@link org.springframework.data.domain.Page}.
     *
     * @param page el objeto Page de Spring Data JPA.
     * @param <T>  tipo de elementos del contenido.
     * @return instancia de PageResponse con todos los metadatos de paginación.
     */
    public static <T> PageResponse<T> from(org.springframework.data.domain.Page<T> page) {
        return new PageResponse<>(
            page.getContent(),
            page.getNumber(),
            page.getSize(),
            page.getTotalElements(),
            page.getTotalPages(),
            page.isFirst(),
            page.isLast()
        );
    }
}
