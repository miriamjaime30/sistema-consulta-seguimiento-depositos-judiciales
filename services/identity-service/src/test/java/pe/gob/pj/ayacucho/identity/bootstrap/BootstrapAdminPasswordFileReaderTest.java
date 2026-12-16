package pe.gob.pj.ayacucho.identity.bootstrap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@DisplayName("Bootstrap admin: lectura de la contraseña desde archivo de secreto")
class BootstrapAdminPasswordFileReaderTest {

    private static final String SAMPLE = "Clave-Sintetica-De-Prueba-9";

    private final BootstrapAdminPasswordFileReader reader = new BootstrapAdminPasswordFileReader();

    @TempDir
    Path dir;

    @Test
    @DisplayName("Lee el contenido y elimina un único salto de línea final (LF o CRLF)")
    void readsAndStripsSingleTrailingNewline() throws IOException {
        assertThat(reader.read(write("lf", SAMPLE + "\n").toString())).isEqualTo(SAMPLE);
        assertThat(reader.read(write("crlf", SAMPLE + "\r\n").toString())).isEqualTo(SAMPLE);
        assertThat(reader.read(write("none", SAMPLE).toString())).isEqualTo(SAMPLE);
    }

    @Test
    @DisplayName("Conserva espacios internos y de borde (la contraseña no se recorta)")
    void preservesSpaces() throws IOException {
        assertThat(reader.read(write("spaces", " a b c d e f \n").toString())).isEqualTo(" a b c d e f ");
    }

    @Test
    @DisplayName("Rechaza ruta no configurada, archivo inexistente o directorio")
    void rejectsMissingPath() {
        assertInvalid(() -> reader.read(null), "password-file");
        assertInvalid(() -> reader.read("  "), "password-file");
        assertInvalid(() -> reader.read(dir.resolve("no-existe").toString()), "no existe");
        assertInvalid(() -> reader.read(dir.toString()), "no existe");
    }

    @Test
    @DisplayName("Rechaza archivo vacío o que solo contiene un salto de línea")
    void rejectsEmpty() throws IOException {
        assertInvalid(() -> reader.read(write("empty", "").toString()), "vacío");
        assertInvalid(() -> reader.read(write("newline", "\n").toString()), "vacío");
    }

    @Test
    @DisplayName("Rechaza contenido multilínea o con caracteres de control")
    void rejectsMultilineAndControlChars() throws IOException {
        assertInvalid(() -> reader.read(write("multi", "linea1\nlinea2\n").toString()), "una sola línea");
        assertInvalid(() -> reader.read(write("double", SAMPLE + "\n\n").toString()), "una sola línea");
        assertInvalid(() -> reader.read(write("tab", "abc\tdef").toString()), "una sola línea");
    }

    @Test
    @DisplayName("Rechaza archivos de más de 1024 bytes")
    void rejectsOversizedFile() throws IOException {
        Path big = write("big", "x".repeat(BootstrapAdminPasswordFileReader.MAX_FILE_BYTES + 1));
        assertInvalid(() -> reader.read(big.toString()), "supera");
    }

    @Test
    @DisplayName("Rechaza contenido que no es UTF-8 válido")
    void rejectsInvalidUtf8() throws IOException {
        Path file = dir.resolve("latin1");
        Files.write(file, new byte[]{'c', 'l', 'a', 'v', (byte) 0xE9, 'x'});
        restrictToOwner(file);
        assertInvalid(() -> reader.read(file.toString()), "UTF-8");
    }

    @Test
    @DisplayName("Ningún mensaje de error incluye el contenido del archivo")
    void errorsNeverContainContent() throws IOException {
        String secret = "Contenido-Secreto-Que-No-Debe-Aparecer";
        Path file = write("leak", secret + "\n" + secret);
        assertThatThrownBy(() -> reader.read(file.toString()))
                .isInstanceOf(BootstrapAdminException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(secret));
    }

    @Test
    @DisplayName("POSIX: rechaza permisos abiertos y acepta 0400/0440/0600/0640")
    void posixPermissions() throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
                "Requiere un sistema de archivos POSIX (se ejecuta en Linux/CI y en el contenedor)");

        for (String allowed : new String[]{"r--------", "r--r-----", "rw-------", "rw-r-----"}) {
            Path file = write("ok-" + allowed.replace('-', '_'), SAMPLE);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(allowed));
            assertThat(reader.read(file.toString())).isEqualTo(SAMPLE);
        }
        for (String denied : new String[]{"rw-r--r--", "rw-rw----", "rw-----w-", "r-------x"}) {
            Path file = write("bad-" + denied.replace('-', '_'), SAMPLE);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(denied));
            assertInvalid(() -> reader.read(file.toString()), "permisos demasiado abiertos");
        }
    }

    private Path write(String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return restrictToOwner(file);
    }

    /** En POSIX deja el archivo en 0600, como un secreto real; así las pruebas no dependen del umask del sistema. */
    static Path restrictToOwner(Path file) throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
        return file;
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String fragment) {
        assertThatThrownBy(call)
                .isInstanceOf(BootstrapAdminException.class)
                .hasMessageContaining(fragment)
                .satisfies(e -> assertThat(((BootstrapAdminException) e).reason())
                        .isEqualTo(BootstrapAdminException.Reason.INVALID_INPUT));
    }
}
