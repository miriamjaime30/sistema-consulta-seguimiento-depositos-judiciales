package pe.gob.pj.ayacucho.identity.bootstrap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Bootstrap admin: runner de un solo uso")
class BootstrapAdminRunnerTest {

    private static final String PASSWORD = "Clave-Runner-Sintetica-77";

    @TempDir
    Path dir;

    private final BootstrapAdminService service = mock(BootstrapAdminService.class);

    @Test
    @DisplayName("Rechaza construirse dentro de un contexto con servidor web")
    void rejectsWebServerContext() {
        try (var webContext = new AnnotationConfigServletWebServerApplicationContext()) {
            assertThatThrownBy(() -> new BootstrapAdminRunner(service, props("x"), new MockEnvironment(), webContext, false))
                    .isInstanceOf(BootstrapAdminException.class)
                    .satisfies(e -> assertThat(((BootstrapAdminException) e).reason())
                            .isEqualTo(BootstrapAdminException.Reason.WEB_CONTEXT_NOT_ALLOWED))
                    // ExitCodeGenerator: Spring Boot usa este código si el fallo ocurre durante el arranque
                    .satisfies(e -> assertThat(((org.springframework.boot.ExitCodeGenerator) e).getExitCode())
                            .isEqualTo(4));
        }
    }

    @Test
    @DisplayName("Rechaza la contraseña entregada como propiedad o variable de entorno, sin invocar el servicio")
    void rejectsInlinePassword(CapturedOutput output) throws IOException {
        MockEnvironment env = new MockEnvironment().withProperty("app.bootstrap-admin.password", PASSWORD);

        int code = runner(props(secretFile().toString()), env).execute();

        assertThat(code).isEqualTo(BootstrapAdminException.Reason.INVALID_INPUT.exitCode());
        verifyNoInteractions(service);
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("Éxito: lee el archivo de secreto, delega en el servicio y devuelve 0 sin registrar la contraseña")
    void successReadsSecretFile(CapturedOutput output) throws IOException {
        UUID id = UUID.randomUUID();
        when(service.createFirstAdministrator("Ana", "Pérez", "admin.demo", "admin@demo.invalid", PASSWORD))
                .thenReturn(new BootstrapAdminService.Result(id, "admin.demo"));

        int code = runner(props(secretFile().toString()), new MockEnvironment()).execute();

        assertThat(code).isZero();
        verify(service).createFirstAdministrator("Ana", "Pérez", "admin.demo", "admin@demo.invalid", PASSWORD);
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("Admin activo existente: código 2")
    void adminAlreadyExistsExitCode() throws IOException {
        when(service.createFirstAdministrator(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new BootstrapAdminException(BootstrapAdminException.Reason.ADMIN_ALREADY_EXISTS, "ya existe"));

        assertThat(runner(props(secretFile().toString()), new MockEnvironment()).execute()).isEqualTo(2);
    }

    @Test
    @DisplayName("Archivo de secreto ausente: código 3 y el servicio no se invoca")
    void missingSecretFile() {
        int code = runner(props(dir.resolve("no-existe").toString()), new MockEnvironment()).execute();

        assertThat(code).isEqualTo(3);
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("Error inesperado: código 1 y no se registra el mensaje de la excepción")
    void unexpectedErrorDoesNotLogMessage(CapturedOutput output) throws IOException {
        when(service.createFirstAdministrator(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("detalle-interno-" + PASSWORD));

        int code = runner(props(secretFile().toString()), new MockEnvironment()).execute();

        assertThat(code).isEqualTo(1);
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }

    @Test
    @DisplayName("Cada causa de rechazo tiene un código de salida distinto y distinto de 0 y 1")
    void distinctExitCodes() {
        var codes = java.util.Arrays.stream(BootstrapAdminException.Reason.values())
                .map(BootstrapAdminException.Reason::exitCode).toList();
        assertThat(codes).doesNotHaveDuplicates().doesNotContain(0, 1);
    }

    private BootstrapAdminRunner runner(BootstrapAdminProperties props, MockEnvironment env) {
        return new BootstrapAdminRunner(service, props, new BootstrapAdminPasswordFileReader(), env,
                new GenericApplicationContext(), false);
    }

    private Path secretFile() throws IOException {
        Path file = dir.resolve("admin_password");
        Files.writeString(file, PASSWORD + "\n");
        return BootstrapAdminPasswordFileReaderTest.restrictToOwner(file);
    }

    private static BootstrapAdminProperties props(String passwordFile) {
        return new BootstrapAdminProperties("admin.demo", "admin@demo.invalid", "Ana", "Pérez", passwordFile);
    }
}
