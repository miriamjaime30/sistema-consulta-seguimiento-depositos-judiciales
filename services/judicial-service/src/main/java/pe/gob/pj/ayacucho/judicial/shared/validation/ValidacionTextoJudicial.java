package pe.gob.pj.ayacucho.judicial.shared.validation;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * TASK-UX-03: reglas de formato compartidas para textos capturados en formularios judiciales.
 *
 * <p>El frontend aplica las mismas expresiones (utils/validacionesFormulario.ts) para informar el error mientras se
 * escribe; el backend las vuelve a aplicar porque nunca confía en la validación del navegador.
 *
 * <p>No son catálogos institucionales: solo impiden contenido que ningún valor legítimo puede tener (dígitos en
 * nombres de personas, símbolos arbitrarios, caracteres de control). No existe en el sistema un padrón oficial de
 * órganos jurisdiccionales, secretarios ni partes procesales contra el cual contrastar estos valores.
 */
public final class ValidacionTextoJudicial {

    /**
     * Nombres de personas: letras Unicode (tildes, diéresis, ñ), espacios, apóstrofos, guiones y puntos.
     * Debe empezar por una letra. Admite nombres compuestos y partículas («De la Cruz», «O'Higgins»).
     */
    public static final String PATRON_NOMBRE_PERSONA = "^\\p{L}[\\p{L}\\p{M} '’.-]*$";

    /**
     * Personas o entidades (órgano jurisdiccional, partes procesales, depositante): letras, dígitos, espacios y la
     * puntuación habitual en razones sociales y denominaciones de juzgados. Debe contener al menos una letra.
     */
    public static final String PATRON_TEXTO_INSTITUCIONAL = "^(?=.*\\p{L})[\\p{L}\\p{M}\\p{N} '’.,&()/°º°ª#-]+$";

    /** Teléfono: 6 a 15 dígitos, «+» inicial opcional y espacios o guiones como separadores. */
    public static final String PATRON_TELEFONO = "^\\+?\\d(?:[\\s-]?\\d){5,14}$";

    /** Número de depósito: mayúsculas, dígitos y separadores habituales; empieza por letra o dígito. */
    public static final String PATRON_NUMERO_DEPOSITO = "^[A-Z0-9][A-Z0-9./-]*$";

    /** Código de relación con el expediente: mayúsculas y guion bajo (p. ej. DEMANDANTE). */
    public static final String PATRON_RELACION_EXPEDIENTE = "^[A-ZÁÉÍÓÚÑ]+(?:_[A-ZÁÉÍÓÚÑ]+)*$";

    /**
     * Monedas admitidas en la CAPTURA de nuevas solicitudes de alta (ISO 4217).
     *
     * <p>TASK-UX-03C: solo soles (PEN). El sistema no tiene soporte de extremo a extremo para otras monedas
     * (conversión, reportes, portal), por lo que USD deja de ofrecerse al registrar. La regla se aplica únicamente al
     * registrar: los depósitos existentes y las solicitudes ya registradas no se modifican ni se revalidan (la
     * aprobación interpreta el payload persistido sin reglas de captura).
     */
    public static final Set<String> MONEDAS_PERMITIDAS = Set.of("PEN");

    private static final Pattern NOMBRE_PERSONA = Pattern.compile(PATRON_NOMBRE_PERSONA);
    private static final Pattern TEXTO_INSTITUCIONAL = Pattern.compile(PATRON_TEXTO_INSTITUCIONAL);
    private static final Pattern RELACION_EXPEDIENTE = Pattern.compile(PATRON_RELACION_EXPEDIENTE);
    private static final Pattern NUMERO_DEPOSITO = Pattern.compile(PATRON_NUMERO_DEPOSITO);

    public static boolean esNumeroDeposito(String valor) {
        return valor != null && NUMERO_DEPOSITO.matcher(valor).matches();
    }

    private ValidacionTextoJudicial() {
    }

    public static boolean esNombrePersona(String valor) {
        return valor != null && NOMBRE_PERSONA.matcher(valor.trim()).matches();
    }

    public static boolean esTextoInstitucional(String valor) {
        return valor != null && TEXTO_INSTITUCIONAL.matcher(valor.trim()).matches();
    }

    /** Normaliza la relación (recorte y mayúsculas) y la valida; lanza IllegalArgumentException si no es válida. */
    public static String normalizarRelacionExpediente(String valor) {
        String normalizada = valor == null ? "" : valor.trim().toUpperCase(Locale.ROOT);
        if (normalizada.isEmpty() || normalizada.length() > 50 || !RELACION_EXPEDIENTE.matcher(normalizada).matches()) {
            throw new IllegalArgumentException(
                "La relación con el expediente debe ser un código en mayúsculas con letras y guion bajo (ej. DEMANDANTE)");
        }
        return normalizada;
    }

    /** Lanza IllegalArgumentException si el valor no es un nombre de persona válido. */
    public static void exigirNombrePersona(String campo, String valor) {
        if (!esNombrePersona(valor)) {
            throw new IllegalArgumentException(
                "El campo '" + campo + "' solo puede contener letras, espacios, apóstrofos, guiones y puntos");
        }
    }

    /**
     * TASK-UX-03C (D4): para textos OPCIONALES (motivo del depósito, observación de la asociación, dirección). Si se
     * informa un valor no vacío debe cumplir la misma regla que aplica el formulario ({@code validarTextoInstitucional});
     * un valor ausente o en blanco se admite.
     */
    public static void exigirTextoInstitucionalOpcional(String campo, String valor) {
        if (valor != null && !valor.isBlank()) {
            exigirTextoInstitucional(campo, valor.trim());
        }
    }

    /** Lanza IllegalArgumentException si el valor no es un texto institucional válido. */
    public static void exigirTextoInstitucional(String campo, String valor) {
        if (!esTextoInstitucional(valor)) {
            throw new IllegalArgumentException(
                "El campo '" + campo + "' contiene caracteres no permitidos; use letras, números y puntuación habitual");
        }
    }
}
