package pe.gob.pj.ayacucho.judicial.expediente.repository;

import pe.gob.pj.ayacucho.judicial.expediente.domain.Expediente;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ExpedienteRepository extends JpaRepository<Expediente, Long> {
    Optional<Expediente> findByNumeroExpediente(String numeroExpediente);
}
