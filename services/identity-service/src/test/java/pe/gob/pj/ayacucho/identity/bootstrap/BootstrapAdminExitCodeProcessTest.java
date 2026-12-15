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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Código de salida real del proceso (JVM separada, ver {@link BootstrapAdminExitCodeProbe}).
 */
@DisplayName("Bootstrap admin: código de salida del proceso")
class BootstrapAdminExitCodeProcessTest {

    private static final String PASSWORD = "Clave-Proceso-Sintetica-31";

    @TempDir
    Path dir;

    @Test
    @DisplayName("Contexto con servidor web: el arranque se aborta antes de abrir el puerto y el proceso termina con 4")
    void webContextExitsWithCode4() throws Exception {
        ProcessResult result = runProbe("web");

        assertThat(result.exitCode()).as(result.output()).isEqualTo(4);
        assertThat(result.output()).contains("no puede ejecutarse con servidor web").doesNotContain("Tomcat started on port");
    }

    @Test
    @DisplayName("exit-on-completion=true: System.exit propaga 0 en éxito")
    void successExitsWithCode0() throws Exception {
        ProcessResult result = runProbe("ok", passwordFile().toString());

        assertThat(result.exitCode()).as(result.output()).isZero();
        assertThat(result.output()).contains("Bootstrap completado").doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("exit-on-completion=true: System.exit propaga 2 si ya existe un administrador activo")
    void adminExistsExitsWithCode2() throws Exception {
        ProcessResult result = runProbe("admin-exists", passwordFile().toString());

        assertThat(result.exitCode()).as(result.output()).isEqualTo(2);
        assertThat(result.output()).contains("ADMIN_ALREADY_EXISTS").doesNotContain(PASSWORD);
    }

    private Path passwordFile() throws IOException {
        Path file = dir.resolve("password");
        Files.writeString(file, PASSWORD + "\n");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
        return file;
    }

    private ProcessResult runProbe(String... args) throws Exception {
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        List<String> command = new ArrayList<>(List.of(java.toString(), "-cp", classpath,
                BootstrapAdminExitCodeProbe.class.getName()));
        command.addAll(List.of(args));

        Path log = dir.resolve("probe-" + args[0] + ".log");
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("El proceso del bootstrap no terminó en 120 s:\n"
                    + Files.readString(log, StandardCharsets.UTF_8));
        }
        return new ProcessResult(process.exitValue(), new String(Files.readAllBytes(log), StandardCharsets.UTF_8));
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
