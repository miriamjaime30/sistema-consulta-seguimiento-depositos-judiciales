package pe.gob.pj.ayacucho.identity.bootstrap;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/**
 * Lee la contraseña del primer administrador desde un archivo de secreto protegido.
 * <ul>
 *   <li>El archivo debe existir, ser regular y no superar {@value #MAX_FILE_BYTES} bytes.</li>
 *   <li>En sistemas POSIX se rechaza si otros usuarios pueden leerlo, escribirlo o ejecutarlo, o si el grupo
 *       puede escribirlo (se admiten {@code 0400}, {@code 0440}, {@code 0600} y {@code 0640}).</li>
 *   <li>El contenido debe ser UTF-8 válido; se elimina un único salto de línea final y se rechaza cualquier otro
 *       salto de línea o carácter de control.</li>
 * </ul>
 * Ningún mensaje de error incluye el contenido del archivo.
 */
public class BootstrapAdminPasswordFileReader {

    static final int MAX_FILE_BYTES = 1024;

    private static final Set<PosixFilePermission> FORBIDDEN_PERMISSIONS = EnumSet.of(
            PosixFilePermission.OTHERS_READ,
            PosixFilePermission.OTHERS_WRITE,
            PosixFilePermission.OTHERS_EXECUTE,
            PosixFilePermission.GROUP_WRITE
    );

    public String read(String passwordFile) {
        if (passwordFile == null || passwordFile.isBlank()) {
            throw invalid("No se configuró app.bootstrap-admin.password-file (archivo de secreto con la contraseña).");
        }
        Path path = Path.of(passwordFile.trim());

        if (!Files.isRegularFile(path)) {
            throw invalid("El archivo de secreto de la contraseña no existe o no es un archivo regular: " + path);
        }
        checkPermissions(path);

        byte[] bytes = null;
        try {
            long size = Files.size(path);
            if (size == 0) {
                throw invalid("El archivo de secreto de la contraseña está vacío: " + path);
            }
            if (size > MAX_FILE_BYTES) {
                throw invalid("El archivo de secreto de la contraseña supera " + MAX_FILE_BYTES + " bytes: " + path);
            }
            bytes = Files.readAllBytes(path);
            String content = decodeStrictUtf8(bytes, path);
            return normalize(content, path);
        } catch (IOException e) {
            throw invalid("No se pudo leer el archivo de secreto de la contraseña: " + path);
        } finally {
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    private static void checkPermissions(Path path) {
        PosixFileAttributeView view = Files.getFileAttributeView(path, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (view == null) {
            // Sistema de archivos sin permisos POSIX (por ejemplo, NTFS en desarrollo): no hay modo que comprobar.
            return;
        }
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path);
            for (PosixFilePermission forbidden : FORBIDDEN_PERMISSIONS) {
                if (permissions.contains(forbidden)) {
                    throw invalid("El archivo de secreto de la contraseña tiene permisos demasiado abiertos (" + forbidden
                            + "). Use 0400, 0440, 0600 o 0640: " + path);
                }
            }
        } catch (IOException e) {
            throw invalid("No se pudieron leer los permisos del archivo de secreto de la contraseña: " + path);
        }
    }

    private static String decodeStrictUtf8(byte[] bytes, Path path) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw invalid("El archivo de secreto de la contraseña no está codificado en UTF-8 válido: " + path);
        }
    }

    private static String normalize(String content, Path path) {
        String value = content;
        if (value.endsWith("\r\n")) {
            value = value.substring(0, value.length() - 2);
        } else if (value.endsWith("\n")) {
            value = value.substring(0, value.length() - 1);
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                throw invalid("El archivo de secreto de la contraseña debe contener una sola línea sin caracteres de control: "
                        + path);
            }
        }
        if (value.isEmpty()) {
            throw invalid("El archivo de secreto de la contraseña está vacío: " + path);
        }
        return value;
    }

    private static BootstrapAdminException invalid(String message) {
        return new BootstrapAdminException(BootstrapAdminException.Reason.INVALID_INPUT, message);
    }
}
