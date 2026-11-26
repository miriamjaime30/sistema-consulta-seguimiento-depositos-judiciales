package pe.gob.pj.ayacucho.identity.security;

import pe.gob.pj.ayacucho.identity.exception.DistributedProtectionUnavailableException;

/**
 * Contrato del servicio distribuido de protección contra ataques de fuerza bruta
 * en la autenticación de usuarios internos (TASK-ID-10, OBS-04, RF-01).
 * <p>
 * Gestiona de forma centralizada y sin estado local los contadores temporales de
 * intentos fallidos ({@code auth:attempts:{id}}) y las banderas de bloqueo temporal
 * ({@code auth:blocked:{id}}) en Redis, aplicando política estricta <em>Fail-Closed</em>
 * ante cualquier indisponibilidad del almacén distribuido (CA-01.3, CA-01.4).
 *
 * @see <a href="../../.kiro/specs/identity-service/design.md">Design §3.4</a>
 */
public interface BruteForceProtectionService {

    /**
     * Consulta si el identificador suministrado posee actualmente un bloqueo temporal vigente en Redis.
     *
     * @param identifier identificador de inicio de sesión ({@code username} o {@code correo})
     * @return {@code true} si existe un bloqueo activo; {@code false} en caso contrario
     * @throws IllegalArgumentException                        si el identificador es nulo o vacío
     * @throws DistributedProtectionUnavailableException       si Redis no está disponible o devuelve un resultado anómalo
     */
    boolean isBlocked(String identifier);

    /**
     * Registra un intento fallido de autenticación para el identificador suministrado.
     * <p>
     * Incrementa el contador temporal en Redis asegurando su ventana de expiración (TTL).
     * Cuando el contador alcanza o supera el umbral configurado ({@code maxAttempts}),
     * establece el bloqueo temporal con su respectivo TTL, elimina el contador de intentos
     * y retorna {@code true}.
     *
     * @param identifier identificador de inicio de sesión ({@code username} o {@code correo})
     * @return {@code true} si este intento alcanzó el umbral y activó el bloqueo temporal;
     *         {@code false} si únicamente se incrementó el contador dentro de la ventana
     * @throws IllegalArgumentException                        si el identificador es nulo o vacío
     * @throws DistributedProtectionUnavailableException       si Redis no está disponible o devuelve un resultado anómalo
     */
    boolean recordFailedAttempt(String identifier);

    /**
     * Reinicia el contador temporal de intentos fallidos tras una autenticación exitosa (CA-01.1).
     * <p>
     * Elimina exclusivamente la clave del contador de intentos ({@code auth:attempts:{id}}),
     * sin eliminar jamás un bloqueo vigente ({@code auth:blocked:{id}}).
     *
     * @param identifier identificador de inicio de sesión ({@code username} o {@code correo})
     * @throws IllegalArgumentException                        si el identificador es nulo o vacío
     * @throws DistributedProtectionUnavailableException       si Redis no está disponible o devuelve un resultado anómalo
     */
    void resetAttempts(String identifier);

    /**
     * Comprueba de manera atómica mediante un script Lua en Redis que el identificador no posea
     * un bloqueo activo ({@code auth:blocked:{id}}) y, únicamente cuando no está bloqueado,
     * elimina exclusivamente la clave del contador de intentos ({@code auth:attempts:{id}})
     * (TASK-ID-11-R1, H-ID11-01).
     * <p>
     * Si {@code auth:blocked:{id}} existe, no elimina ninguna clave ni altera su TTL y retorna
     * {@code false}. Si no existe bloqueo, elimina únicamente {@code auth:attempts:{id}} y retorna
     * {@code true}.
     * <p>
     * <strong>Límite de la garantía:</strong> esta operación hace atómicos únicamente la
     * comprobación de bloqueo y el reinicio de intentos dentro de Redis; no constituye una
     * transacción distribuida atómica junto con la posterior emisión y persistencia de tokens
     * en PostgreSQL.
     *
     * @param identifier identificador de inicio de sesión ({@code username} o {@code correo})
     * @return {@code true} si no existía bloqueo activo y se restableció el contador de intentos;
     *         {@code false} si el identificador se encuentra bloqueado
     * @throws IllegalArgumentException                        si el identificador es nulo o vacío
     * @throws DistributedProtectionUnavailableException       si Redis no está disponible o devuelve un resultado anómalo
     */
    boolean checkNotBlockedAndResetAttempts(String identifier);

    /**
     * Establece explícitamente un bloqueo temporal en Redis para el identificador suministrado
     * por la duración configurada en {@code lockDurationMinutes} y elimina su contador de intentos.
     * Utilizado para propagar bloqueos hacia alias (ej. correo de una cuenta bloqueada por username)
     * para mitigar H-ID11-02 (TASK-ID-15).
     *
     * @param identifier identificador de inicio de sesión ({@code username} o {@code correo})
     * @throws IllegalArgumentException                  si el identificador es nulo o vacío
     * @throws DistributedProtectionUnavailableException si Redis no está disponible o devuelve un resultado anómalo
     */
    void block(String identifier);
}
