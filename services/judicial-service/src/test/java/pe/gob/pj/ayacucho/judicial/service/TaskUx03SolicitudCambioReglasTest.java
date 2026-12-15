package pe.gob.pj.ayacucho.judicial.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import pe.gob.pj.ayacucho.judicial.audit.repository.AuditoriaJudicialRepository;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.beneficiary.repository.BeneficiarioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.domain.SolicitudCambio;
import pe.gob.pj.ayacucho.judicial.change_request.domain.TipoCambio;
import pe.gob.pj.ayacucho.judicial.change_request.dto.RegistrarSolicitudCambioRequest;
import pe.gob.pj.ayacucho.judicial.change_request.repository.SolicitudCambioRepository;
import pe.gob.pj.ayacucho.judicial.change_request.service.SolicitudCambioService;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoVersion;
import pe.gob.pj.ayacucho.judicial.deposit.domain.EstadoDeposito;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoJudicialRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.DepositoVersionRepository;
import pe.gob.pj.ayacucho.judicial.deposit.repository.HistorialDepositoRepository;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.shared.exception.SolicitudDuplicadaException;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TASK-UX-03: reglas de integridad añadidas al registro de solicitudes de alta y de modificación de depósitos.
 * Pruebas unitarias sin base de datos: el bloqueo transaccional se verifica por su orden de invocación.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TASK-UX-03 — Reglas de registro de solicitudes de depósito")
class TaskUx03SolicitudCambioReglasTest {

    @Mock private SolicitudCambioRepository solicitudRepository;
    @Mock private DepositoJudicialRepository depositoRepository;
    @Mock private DepositoVersionRepository versionRepository;
    @Mock private HistorialDepositoRepository historialRepository;
    @Mock private ExpedienteRepository expedienteRepository;
    @Mock private BeneficiarioRepository beneficiarioRepository;
    @Mock private BeneficiarioExpedienteRepository asociacionRepository;
    @Mock private AuditoriaJudicialService auditoria;
    @Mock private AuditoriaJudicialRepository auditoriaRepository;
    @Mock private OutboxService outboxService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private SolicitudCambioService service;
    private final UUID solicitante = UUID.randomUUID();
    private Expediente expediente;

    @BeforeEach
    void setUp() {
        service = new SolicitudCambioService(
            solicitudRepository, depositoRepository, versionRepository, historialRepository,
            expedienteRepository, beneficiarioRepository, asociacionRepository, auditoria,
            auditoriaRepository, outboxService, objectMapper);
        expediente = Expediente.builder()
            .idExpediente(20L)
            .numeroExpediente("00999-2026-0-0501-JR-CI-01")
            .anio(2026)
            .build();
        when(expedienteRepository.findById(20L)).thenReturn(Optional.of(expediente));
        when(solicitudRepository.saveAndFlush(any(SolicitudCambio.class))).thenAnswer(inv -> {
            SolicitudCambio s = inv.getArgument(0);
            s.setIdSolicitudCambio(900L);
            return s;
        });
    }

    private static String alta(String numero, String moneda, Instant fecha) {
        return "{\"numeroDeposito\":\"" + numero + "\",\"depositante\":\"Empresa Andina S.A.C.\","
            + "\"moneda\":\"" + moneda + "\",\"monto\":1500.00,\"fechaEmision\":\"" + fecha + "\","
            + "\"organoJurisdiccional\":\"1.er Juzgado Civil de Huamanga\",\"secretario\":\"Rosa Quispe\","
            + "\"demandante\":\"Ana Rojas\",\"demandado\":\"Luis Pérez\"}";
    }

    private SolicitudCambio registrarAlta(String payload) {
        service.registrar(new RegistrarSolicitudCambioRequest(null, 20L, TipoCambio.ALTA_DEPOSITO, null, payload, null),
            solicitante, "127.0.0.1");
        var captor = org.mockito.ArgumentCaptor.forClass(SolicitudCambio.class);
        verify(solicitudRepository).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("ALTA_DEPOSITO: unicidad del número de depósito")
    class UnicidadNumero {

        @Test
        @DisplayName("bloquea por número ANTES de comprobar depósitos y altas abiertas, y luego persiste")
        void bloqueaAntesDeComprobar() {
            when(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-2026-0999")).thenReturn(false);
            when(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-2026-0999")).thenReturn(false);

            registrarAlta(alta("DEP-2026-0999", "PEN", Instant.now().minus(1, ChronoUnit.DAYS)));

            InOrder orden = inOrder(solicitudRepository, depositoRepository);
            orden.verify(solicitudRepository).bloquearClaveTransaccional("scs:deposito:numero:DEP-2026-0999");
            orden.verify(depositoRepository).existsByNumeroDepositoIgnoreCase("DEP-2026-0999");
            orden.verify(solicitudRepository).existeAltaDepositoAbiertaConNumero("DEP-2026-0999");
            orden.verify(solicitudRepository).saveAndFlush(any(SolicitudCambio.class));
        }

        @Test
        @DisplayName("rechaza con 409 si ya existe un alta pendiente u observada con el mismo número")
        void rechazaAltaAbiertaDuplicada() {
            when(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-2026-0999")).thenReturn(false);
            when(solicitudRepository.existeAltaDepositoAbiertaConNumero("DEP-2026-0999")).thenReturn(true);

            assertThatThrownBy(() -> service.registrar(new RegistrarSolicitudCambioRequest(
                    null, 20L, TipoCambio.ALTA_DEPOSITO, null,
                    alta("DEP-2026-0999", "PEN", Instant.now().minus(1, ChronoUnit.DAYS)), null),
                solicitante, "127.0.0.1"))
                .isInstanceOf(SolicitudDuplicadaException.class)
                .hasMessageContaining("solicitud de alta abierta");
            verify(solicitudRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("rechaza con 409 si el número ya pertenece a un depósito registrado")
        void rechazaDepositoExistente() {
            // TASK-UX-03C (D2): la comprobación no distingue mayúsculas (cubre depósitos históricos en minúsculas).
            when(depositoRepository.existsByNumeroDepositoIgnoreCase("DEP-2026-0999")).thenReturn(true);

            assertThatThrownBy(() -> service.registrar(new RegistrarSolicitudCambioRequest(
                    null, 20L, TipoCambio.ALTA_DEPOSITO, null,
                    alta("DEP-2026-0999", "PEN", Instant.now().minus(1, ChronoUnit.DAYS)), null),
                solicitante, "127.0.0.1"))
                .isInstanceOf(SolicitudDuplicadaException.class);
            verify(solicitudRepository, never()).saveAndFlush(any());
        }
    }

    @Nested
    @DisplayName("ALTA_DEPOSITO: reglas de captura")
    class ReglasCaptura {

        private void esperarRechazo(String payload, String fragmento) {
            assertThatThrownBy(() -> service.registrar(new RegistrarSolicitudCambioRequest(
                    null, 20L, TipoCambio.ALTA_DEPOSITO, null, payload, null), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(fragmento);
            verify(solicitudRepository, never()).saveAndFlush(any());
            verify(solicitudRepository, never()).bloquearClaveTransaccional(any());
        }

        @Test
        @DisplayName("TASK-UX-03C: solo admite PEN en la captura (USD, EUR y textos libres se rechazan)")
        void monedaControlada() {
            esperarRechazo(alta("DEP-1", "USD", Instant.now().minus(1, ChronoUnit.DAYS)), "moneda");
            esperarRechazo(alta("DEP-1", "usd", Instant.now().minus(1, ChronoUnit.DAYS)), "moneda");
            esperarRechazo(alta("DEP-1", "EUR", Instant.now().minus(1, ChronoUnit.DAYS)), "moneda");
            esperarRechazo(alta("DEP-1", "SOLES", Instant.now().minus(1, ChronoUnit.DAYS)), "moneda");
        }

        @Test
        @DisplayName("acepta PEN y la moneda en minúsculas se normaliza")
        void monedaPenNormalizada() throws Exception {
            SolicitudCambio guardada = registrarAlta(alta("DEP-2", "pen", Instant.now().minus(1, ChronoUnit.DAYS)));
            assertThat(objectMapper.readTree(guardada.getDatosPropuestos()).get("moneda").asText()).isEqualTo("PEN");
        }

        @Test
        @DisplayName("rechaza una fecha de emisión futura")
        void fechaFutura() {
            esperarRechazo(alta("DEP-1", "PEN", Instant.now().plus(1, ChronoUnit.DAYS)), "posterior");
        }

        @Test
        @DisplayName("rechaza una fecha de emisión anterior al año del expediente")
        void fechaAnteriorAlAnioDelExpediente() {
            esperarRechazo(alta("DEP-1", "PEN", Instant.parse("2025-12-31T10:00:00Z")), "anterior al año del expediente");
        }

        @Test
        @DisplayName("rechaza dígitos en el nombre del secretario y símbolos arbitrarios en las partes")
        void formatoDeTextos() {
            String base = alta("DEP-1", "PEN", Instant.now().minus(1, ChronoUnit.DAYS));
            esperarRechazo(base.replace("Rosa Quispe", "Rosa 123"), "secretario");
            esperarRechazo(base.replace("Ana Rojas", "Ana <script>"), "demandante");
            esperarRechazo(base.replace("Empresa Andina S.A.C.", "12345"), "depositante");
        }

        @Test
        @DisplayName("TASK-UX-03C (D4): el motivo del depósito (opcional) cumple la regla de texto del formulario")
        void motivoDepositoConRegla() throws Exception {
            String base = alta("DEP-3", "PEN", Instant.now().minus(1, ChronoUnit.DAYS));
            esperarRechazo(base.replace("}", ",\"motivoDeposito\":\"Pensión <b>\"}"), "motivoDeposito");
            SolicitudCambio guardada = registrarAlta(base.replace("}", ",\"motivoDeposito\":\"Pensión alimenticia N.° 5\"}"));
            assertThat(objectMapper.readTree(guardada.getDatosPropuestos()).get("motivoDeposito").asText())
                .isEqualTo("Pensión alimenticia N.° 5");
        }

        @Test
        @DisplayName("rechaza números de depósito en minúsculas o con símbolos (evita eludir la unicidad por mayúsculas)")
        void numeroDepositoCanonico() {
            esperarRechazo(alta("dep-2026-0999", "PEN", Instant.now().minus(1, ChronoUnit.DAYS)), "mayúsculas");
            esperarRechazo(alta("DEP 2026#1", "PEN", Instant.now().minus(1, ChronoUnit.DAYS)), "mayúsculas");
        }
    }

    @Nested
    @DisplayName("MODIFICACION_DEPOSITO: identidad del depósito y cambios efectivos")
    class Modificacion {

        private DepositoJudicial deposito;

        @BeforeEach
        void preparar() {
            deposito = DepositoJudicial.builder()
                .idDeposito(100L)
                .expediente(expediente)
                .numeroDeposito("DEP-DEV-DEMO-0001")
                .depositante("Consignante")
                .moneda("PEN")
                .monto(new BigDecimal("1500.00"))
                .estadoDeposito(EstadoDeposito.PENDIENTE_PROVEIDO)
                .build();
            DepositoVersion vigente = DepositoVersion.builder()
                .idVersion(50L)
                .deposito(deposito)
                .organoJurisdiccional("1er Juzgado Civil")
                .secretario("Rosa Quispe")
                .demandante("Ana Rojas")
                .demandado("Luis Pérez")
                .motivoDeposito("Pensión")
                .esVigente(true)
                .build();
            when(depositoRepository.findByIdWithLock(100L)).thenReturn(Optional.of(deposito));
            when(solicitudRepository.existsByDeposito_IdDepositoAndTipoCambioInAndEstadoSolicitudIn(
                eq(100L), anyCollection(), anyCollection())).thenReturn(false);
            when(versionRepository.findVersionVigente(100L)).thenReturn(Optional.of(vigente));
        }

        /** Payload de modificación; si {@code extra} no indica el número verificado, se envía el del depósito. */
        private RegistrarSolicitudCambioRequest mod(String secretario, String extra) {
            return modConMotivo(secretario, "Rectificación de datos", extra.contains("numeroDepositoVerificado")
                ? extra : extra + ",\"numeroDepositoVerificado\":\"DEP-DEV-DEMO-0001\"");
        }

        private RegistrarSolicitudCambioRequest modConMotivo(String secretario, String motivo, String extra) {
            String payload = "{\"organoJurisdiccional\":\"1er Juzgado Civil\",\"secretario\":\"" + secretario + "\","
                + "\"demandante\":\"Ana Rojas\",\"demandado\":\"Luis Pérez\",\"motivoCambio\":"
                + objectMapperTexto(motivo) + extra + "}";
            return new RegistrarSolicitudCambioRequest(100L, null, TipoCambio.MODIFICACION_DEPOSITO, null, payload, null);
        }

        private String objectMapperTexto(String texto) {
            try {
                return objectMapper.writeValueAsString(texto);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Test
        @DisplayName("TASK-UX-03C (D5): rechaza la modificación si no indica el número de depósito verificado")
        void numeroVerificadoObligatorio() {
            assertThatThrownBy(() -> service.registrar(
                    modConMotivo("Marta Huamán", "Rectificación de datos", ""), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("numeroDepositoVerificado");
            assertThatThrownBy(() -> service.registrar(
                    mod("Marta Huamán", ",\"numeroDepositoVerificado\":\"   \""), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("numeroDepositoVerificado");
            verify(solicitudRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("TASK-UX-03C (D2): el número verificado se compara sin distinguir mayúsculas")
        void numeroVerificadoSinDistinguirMayusculas() {
            service.registrar(mod("Marta Huamán", ",\"numeroDepositoVerificado\":\"dep-dev-demo-0001\""),
                solicitante, "127.0.0.1");
            verify(solicitudRepository).saveAndFlush(any(SolicitudCambio.class));
        }

        @ParameterizedTest(name = "[{index}] motivo=«{0}»")
        @ValueSource(strings = {"   ", "Corrige", "Rect.  ", "1234567890", "2026-11-30 / 15", "..........,"})
        @DisplayName("TASK-UX-03C (D4): rechaza motivos vacíos, de menos de 10 caracteres o sin letras")
        void motivoInsuficiente(String motivo) {
            assertThatThrownBy(() -> service.registrar(
                    modConMotivo("Marta Huamán", motivo, ",\"numeroDepositoVerificado\":\"DEP-DEV-DEMO-0001\""),
                    solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("motivoCambio");
            verify(solicitudRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("TASK-UX-03C (D4): mensajes claros para motivo vacío, corto y sin letras")
        void motivoMensajes() {
            String verificado = ",\"numeroDepositoVerificado\":\"DEP-DEV-DEMO-0001\"";
            assertThatThrownBy(() -> service.registrar(modConMotivo("Marta Huamán", "", verificado), solicitante, "127.0.0.1"))
                .hasMessageContaining("es obligatorio");
            assertThatThrownBy(() -> service.registrar(modConMotivo("Marta Huamán", "  Corrige  ", verificado), solicitante, "127.0.0.1"))
                .hasMessageContaining("al menos 10 caracteres");
            assertThatThrownBy(() -> service.registrar(modConMotivo("Marta Huamán", "1234567890", verificado), solicitante, "127.0.0.1"))
                .hasMessageContaining("al menos una letra");
            assertThatThrownBy(() -> service.registrar(modConMotivo("Marta Huamán", "a".repeat(501), verificado), solicitante, "127.0.0.1"))
                .hasMessageContaining("500");
        }

        @ParameterizedTest(name = "[{index}] motivo válido de {0} caracteres")
        @ValueSource(ints = {10, 500})
        @DisplayName("TASK-UX-03C (D4): acepta motivos de 10 a 500 caracteres con letras, incluso con dígitos y puntuación")
        void motivoValido(int largo) throws Exception {
            String motivo = ("Res. N.° 123-2026: rectificación " + "x".repeat(largo)).substring(0, largo);
            service.registrar(modConMotivo("Marta Huamán", motivo, ",\"numeroDepositoVerificado\":\"DEP-DEV-DEMO-0001\""),
                solicitante, "127.0.0.1");
            var captor = org.mockito.ArgumentCaptor.forClass(SolicitudCambio.class);
            verify(solicitudRepository).saveAndFlush(captor.capture());
            assertThat(objectMapper.readTree(captor.getValue().getDatosPropuestos()).get("motivoCambio").asText())
                .isEqualTo(motivo);
        }

        @Test
        @DisplayName("rechaza una solicitud sin cambios respecto de la versión vigente")
        void sinCambios() {
            assertThatThrownBy(() -> service.registrar(mod("Rosa Quispe", ""), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no contiene cambios");
            verify(solicitudRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("rechaza si el número verificado no corresponde al depósito indicado por ID")
        void numeroVerificadoNoCorresponde() {
            assertThatThrownBy(() -> service.registrar(
                    mod("Marta Huamán", ",\"numeroDepositoVerificado\":\"DEP-SYNTH-T85-0002\""), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no corresponde");
            verify(solicitudRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("acepta un cambio real con número verificado coincidente y no persiste el número verificado")
        void cambioRealConNumeroCoincidente() throws Exception {
            service.registrar(mod("Marta Huamán", ",\"numeroDepositoVerificado\":\"DEP-DEV-DEMO-0001\""),
                solicitante, "127.0.0.1");
            var captor = org.mockito.ArgumentCaptor.forClass(SolicitudCambio.class);
            verify(solicitudRepository).saveAndFlush(captor.capture());
            var json = objectMapper.readTree(captor.getValue().getDatosPropuestos());
            assertThat(json.get("secretario").asText()).isEqualTo("Marta Huamán");
            assertThat(json.has("numeroDepositoVerificado")).isFalse();
        }

        @Test
        @DisplayName("rechaza dígitos en el nombre del secretario propuesto")
        void secretarioConDigitos() {
            assertThatThrownBy(() -> service.registrar(mod("Secretario 01", ""), solicitante, "127.0.0.1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("secretario");
        }
    }
}
