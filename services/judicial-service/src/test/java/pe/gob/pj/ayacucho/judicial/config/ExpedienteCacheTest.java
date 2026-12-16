package pe.gob.pj.ayacucho.judicial.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import pe.gob.pj.ayacucho.judicial.audit.service.AuditoriaJudicialService;
import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ActualizarExpedienteRequest;
import pe.gob.pj.ayacucho.judicial.expediente.dto.ExpedienteResponse;
import pe.gob.pj.ayacucho.judicial.expediente.repository.ExpedienteRepository;
import pe.gob.pj.ayacucho.judicial.expediente.service.ExpedienteService;
import pe.gob.pj.ayacucho.judicial.shared.service.OutboxService;

/**
 * Verifica el patrón Cache-Aside de {@link ExpedienteService}: la segunda lectura no llega a la base
 * de datos y una actualización invalida la entrada. Usa una caché en memoria; la configuración de
 * Redis (serialización) se prueba aparte, sin servidor.
 */
@SpringJUnitConfig(ExpedienteCacheTest.Config.class)
class ExpedienteCacheTest {

    private static final String NUMERO = "00125-2025-0-0501-JR-FA-01";

    @Configuration
    @Import(CacheConfig.class)
    static class Config {
        @Bean CacheManager cacheManager() { return new ConcurrentMapCacheManager(); }
        @Bean ExpedienteRepository expedienteRepository() { return mock(ExpedienteRepository.class); }
        @Bean AuditoriaJudicialService auditoria() { return mock(AuditoriaJudicialService.class); }
        @Bean OutboxService outboxService() { return mock(OutboxService.class); }
        @Bean ExpedienteService expedienteService(ExpedienteRepository repo, AuditoriaJudicialService auditoria,
                                                  OutboxService outbox) {
            return new ExpedienteService(repo, auditoria, outbox, new ObjectMapper().findAndRegisterModules());
        }
    }

    @Autowired ExpedienteService service;
    @Autowired ExpedienteRepository repo;
    @Autowired CacheManager cacheManager;

    private Expediente expediente;

    @BeforeEach
    void setUp() {
        cacheManager.getCacheNames().forEach(n -> cacheManager.getCache(n).clear());
        reset(repo);
        expediente = new Expediente(1L, NUMERO, 2025, "0501", "JR", "FA", "01", "EN_TRAMITE",
            "Alimentos", "Juez Demo", "Secretario Demo", Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z"));
        when(repo.findById(1L)).thenReturn(Optional.of(expediente));
        when(repo.findByNumeroExpediente(NUMERO)).thenReturn(Optional.of(expediente));
        when(repo.save(any(Expediente.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void segundaConsultaPorIdSeSirveDesdeLaCache() {
        ExpedienteResponse primera = service.buscarPorId(1L);
        ExpedienteResponse segunda = service.buscarPorId(1L);

        assertThat(segunda).isEqualTo(primera);
        verify(repo, times(1)).findById(1L);
    }

    @Test
    void segundaConsultaPorNumeroSeSirveDesdeLaCache() {
        service.buscarPorNumero(NUMERO);
        service.buscarPorNumero("  " + NUMERO + " ");

        verify(repo, times(1)).findByNumeroExpediente(NUMERO);
    }

    @Test
    void actualizarInvalidaLasEntradasDelExpediente() {
        service.buscarPorId(1L);
        service.buscarPorNumero(NUMERO);

        service.actualizar(1L, new ActualizarExpedienteRequest(null, "Alimentos y tenencia", null, null),
            UUID.randomUUID(), "127.0.0.1");

        assertThat(service.buscarPorId(1L).materia()).isEqualTo("Alimentos y tenencia");
        assertThat(service.buscarPorNumero(NUMERO).materia()).isEqualTo("Alimentos y tenencia");
        verify(repo, times(2)).findByNumeroExpediente(NUMERO);
    }

    @Test
    void noSeCacheanLosExpedientesInexistentes() {
        when(repo.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.buscarPorId(99L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.buscarPorId(99L)).isInstanceOf(RuntimeException.class);
        verify(repo, times(2)).findById(99L);
    }

    @Test
    void elSerializadorDeRedisConservaTodosLosCampos() {
        ExpedienteResponse original = ExpedienteResponse.from(expediente);
        var serializador = CacheConfig.serializadorExpediente();

        ExpedienteResponse leido = serializador.deserialize(serializador.serialize(original));

        assertThat(leido).isEqualTo(original);
    }
}
