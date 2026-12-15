package pe.gob.pj.ayacucho.judicial.expediente.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validador flexible de números de expediente judicial conforme a la estructura del Poder Judicial:
 * [secuencial]-[año]-[incidente]-[distrito]-[órgano]-[especialidad]-[juzgado]
 * Ejemplo: 00347-2024-0-1501-JR-FA-01
 * 
 * Reglas (Observation 5):
 * 1. Formato no excesivamente rígido: admite variaciones en el número secuencial (4-6 dígitos),
 *    código distrital (2-6 caracteres alfanuméricos), órgano (1-5 letras), especialidad (1-5 letras)
 *    y número de juzgado (1-3 dígitos).
 * 2. Conservación textual estricta: los ceros a la izquierda (ej. '00347', '01') se preservan.
 * 3. Coherencia interna: si se comparan con la entidad Expediente, el año y juzgado extraídos
 *    no deben contradecir los atributos numéricos o textuales.
 */
public final class ExpedienteValidator {

    private static final Pattern EXPEDIENTE_PATTERN = Pattern.compile(
        "^([0-9]{4,6})-([0-9]{4})-([0-9]{1,2})-([0-9A-Za-z]{2,6})-([A-Za-z]{1,5})-([A-Za-z]{1,5})-([0-9]{1,3})$"
    );

    private ExpedienteValidator() {
    }

    public static boolean esFormatoValido(String numeroExpediente) {
        if (numeroExpediente == null || numeroExpediente.isBlank()) {
            return false;
        }
        return EXPEDIENTE_PATTERN.matcher(numeroExpediente.trim()).matches();
    }

    public static void validarCoherencia(Expediente expediente) {
        if (expediente == null) {
            throw new IllegalArgumentException("El expediente no puede ser nulo");
        }
        String numero = expediente.getNumeroExpediente();
        if (numero == null || numero.isBlank()) {
            throw new IllegalArgumentException("El número de expediente es obligatorio");
        }
        Matcher matcher = EXPEDIENTE_PATTERN.matcher(numero.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Formato de expediente inválido: " + numero +
                ". Debe seguir la estructura secuencial-año-incidente-distrito-órgano-especialidad-juzgado (ej. 00347-2024-0-1501-JR-FA-01)");
        }

        int anioExtraido = Integer.parseInt(matcher.group(2));
        if (expediente.getAnio() != null && expediente.getAnio() != anioExtraido) {
            throw new IllegalArgumentException("Incoherencia en expediente: el año del número (" + anioExtraido +
                ") no coincide con el campo año (" + expediente.getAnio() + ")");
        }

        String juzgadoExtraido = matcher.group(7);
        if (expediente.getNumeroJuzgado() != null && !expediente.getNumeroJuzgado().equals(juzgadoExtraido)) {
            throw new IllegalArgumentException("Incoherencia en expediente: el número de juzgado (" + juzgadoExtraido +
                ") no coincide con el campo numeroJuzgado (" + expediente.getNumeroJuzgado() + ")");
        }

        // TASK-UX-03 (G): el distrito/sede, el tipo de órgano y la especialidad también forman parte del número
        // oficial; sus atributos no pueden contradecirlo (antes podían registrarse, p. ej., «AYAC» o «CIVIL» con un
        // número 0501-JR-CI). La comparación de letras no distingue mayúsculas.
        exigirCoincidencia("código de distrito judicial", matcher.group(4), expediente.getCodigoDistritoJudicial());
        exigirCoincidencia("tipo de órgano", matcher.group(5), expediente.getTipoOrgano());
        exigirCoincidencia("especialidad", matcher.group(6), expediente.getEspecialidad());
    }

    private static void exigirCoincidencia(String nombre, String extraido, String atributo) {
        if (atributo != null && !atributo.trim().equalsIgnoreCase(extraido)) {
            throw new IllegalArgumentException("Incoherencia en expediente: el " + nombre + " del número (" + extraido
                + ") no coincide con el valor indicado (" + atributo + ")");
        }
    }

    /**
     * TASK-UX-03 (A, G): forma canónica de un número oficial (sin espacios en los extremos y en mayúsculas).
     * Los segmentos alfabéticos del número oficial se escriben en mayúsculas (p. ej. JR, CI).
     */
    public static String normalizar(String numeroExpediente) {
        return numeroExpediente == null ? null : numeroExpediente.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
