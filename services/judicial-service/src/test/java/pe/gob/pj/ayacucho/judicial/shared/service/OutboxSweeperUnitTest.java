package pe.gob.pj.ayacucho.judicial.shared.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import pe.gob.pj.ayacucho.judicial.shared.domain.EstadoPublicacion;
import pe.gob.pj.ayacucho.judicial.shared.domain.OutboxEvent;
import pe.gob.pj.ayacucho.judicial.shared.metrics.OutboxMetrics;
import pe.gob.pj.ayacucho.judicial.shared.repository.OutboxEventRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxSweeperUnitTest {

    private EntityManager entityManager;
    private OutboxEventRepository outboxEventRepository;
    private FullJitterBackoff jitterBackoff;
    private OutboxMetrics metrics;
    private OutboxSweeperService sweeperService;

    @BeforeEach
    void setUp() {
        entityManager = mock(EntityManager.class);
        outboxEventRepository = mock(OutboxEventRepository.class);
        jitterBackoff = mock(FullJitterBackoff.class);
        metrics = mock(OutboxMetrics.class);

        sweeperService = new OutboxSweeperService(outboxEventRepository, jitterBackoff, metrics);
        ReflectionTestUtils.setField(sweeperService, "entityManager", entityManager);
    }

    @Test
    @DisplayName("Sweeper recupera evento con lease expirado (< 5 reintentos) hacia PENDIENTE con Full Jitter")
    void recuperaLeaseExpiradoAPendiente() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .bloqueadoHasta(Instant.now().minusSeconds(10))
                .reintentos(1)
                .maxReintentos(5)
                .build();

        Query query = mock(Query.class);
        when(entityManager.createNativeQuery(anyString(), eq(OutboxEvent.class))).thenReturn(query);
        when(query.setParameter(eq("ahora"), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(evento));

        when(jitterBackoff.calcularProximoIntento(eq(2), any())).thenReturn(Instant.now().plusSeconds(15));
        when(outboxEventRepository.registrarReintentoFallido(eq(idEvento), eq(tokenLease), any(), anyString()))
                .thenReturn(1);

        int recuperados = sweeperService.barrerLeasesExpirados();

        assertEquals(1, recuperados);
        verify(outboxEventRepository).registrarReintentoFallido(eq(idEvento), eq(tokenLease), any(), contains("Sweeper"));
        verify(metrics).incrementRetrying();
        verify(metrics).incrementLeaseConflicts();
        verify(metrics, never()).incrementFailed();
    }

    @Test
    @DisplayName("Sweeper pasa a FALLIDO evento con lease expirado si ya alcanzó el límite máximo de reintentos")
    void pasaAFallidoAlAlcanzarLimite() {
        UUID idEvento = UUID.randomUUID();
        UUID tokenLease = UUID.randomUUID();
        OutboxEvent evento = OutboxEvent.builder()
                .idEvento(idEvento)
                .tipoEvento("DEPOSITO_REGISTRADO")
                .estadoPublicacion(EstadoPublicacion.EN_PROCESO)
                .tokenLease(tokenLease)
                .bloqueadoHasta(Instant.now().minusSeconds(10))
                .reintentos(4) // Siguiente intento es 5 = maxReintentos
                .maxReintentos(5)
                .build();

        Query query = mock(Query.class);
        when(entityManager.createNativeQuery(anyString(), eq(OutboxEvent.class))).thenReturn(query);
        when(query.setParameter(eq("ahora"), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(evento));

        when(outboxEventRepository.registrarFalloTerminal(eq(idEvento), eq(tokenLease), anyString()))
                .thenReturn(1);

        int recuperados = sweeperService.barrerLeasesExpirados();

        assertEquals(1, recuperados);
        verify(outboxEventRepository).registrarFalloTerminal(eq(idEvento), eq(tokenLease), contains("Sweeper"));
        verify(metrics).incrementFailed();
        verify(metrics).incrementLeaseConflicts();
        verify(metrics, never()).incrementRetrying();
    }
}
