package pe.gob.pj.ayacucho.judicial.deposit.repository;

import pe.gob.pj.ayacucho.judicial.deposit.domain.DepositoJudicial;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DepositoJudicialRepository extends JpaRepository<DepositoJudicial, Long> {
    Optional<DepositoJudicial> findByNumeroDeposito(String numeroDeposito);
}
