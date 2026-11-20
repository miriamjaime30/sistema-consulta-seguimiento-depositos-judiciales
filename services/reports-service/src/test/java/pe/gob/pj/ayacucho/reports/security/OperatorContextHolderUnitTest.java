package pe.gob.pj.ayacucho.reports.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pruebas Unitarias del Ciclo de Vida de OperatorContextHolder")
class OperatorContextHolderUnitTest {

    @BeforeEach
    @AfterEach
    void tearDown() {
        OperatorContextHolder.clear();
    }

    @Test
    @DisplayName("setOperator y getOperator establecen y retornan el operador correctamente")
    void testSetAndGetOperator() {
        UUID op = UUID.randomUUID();
        OperatorContextHolder.setOperator(op);
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(op);

        OperatorContextHolder.setOperator(null);
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @DisplayName("restore restaura el UUID previo o limpia si era null")
    void testRestore() {
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();

        OperatorContextHolder.setOperator(op1);
        OperatorContextHolder.restore(op2);
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(op2);

        OperatorContextHolder.restore(null);
        assertThat(OperatorContextHolder.getOperator()).isNull();
    }

    @Test
    @DisplayName("withOperator ejecuta la acción y restaura el contexto previo al finalizar")
    void testWithOperatorSuccess() {
        UUID outer = UUID.randomUUID();
        UUID inner = UUID.randomUUID();

        OperatorContextHolder.setOperator(outer);

        String result = OperatorContextHolder.withOperator(inner, () -> {
            assertThat(OperatorContextHolder.getOperator()).isEqualTo(inner);
            return "SUCCESS";
        });

        assertThat(result).isEqualTo("SUCCESS");
        assertThat(OperatorContextHolder.getOperator()).isEqualTo(outer);
    }

    @Test
    @DisplayName("withOperator restaura el contexto previo incluso ante excepciones")
    void testWithOperatorException() {
        UUID outer = UUID.randomUUID();
        UUID inner = UUID.randomUUID();

        OperatorContextHolder.setOperator(outer);

        assertThatThrownBy(() -> OperatorContextHolder.withOperator(inner, () -> {
            assertThat(OperatorContextHolder.getOperator()).isEqualTo(inner);
            throw new RuntimeException("Fallo intencional");
        })).isInstanceOf(RuntimeException.class).hasMessage("Fallo intencional");

        assertThat(OperatorContextHolder.getOperator()).isEqualTo(outer);
    }

    @Test
    @DisplayName("OperatorScope try-with-resources restaura el contexto previo al cerrar")
    void testOperatorScope() {
        UUID outer = UUID.randomUUID();
        UUID inner = UUID.randomUUID();

        OperatorContextHolder.setOperator(outer);

        try (OperatorContextHolder.OperatorScope scope = OperatorContextHolder.openScope(inner)) {
            assertThat(OperatorContextHolder.getOperator()).isEqualTo(inner);
            assertThat(scope.getPreviousOperator()).isEqualTo(outer);
        }

        assertThat(OperatorContextHolder.getOperator()).isEqualTo(outer);
    }
}
