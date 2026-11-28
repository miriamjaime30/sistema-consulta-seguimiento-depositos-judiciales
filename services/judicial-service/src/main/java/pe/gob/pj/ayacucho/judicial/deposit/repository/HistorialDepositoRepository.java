package pe.gob.pj.ayacucho.judicial.deposit.repository;

import pe.gob.pj.ayacucho.judicial.deposit.domain.HistorialDeposito;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface HistorialDepositoRepository extends JpaRepository<HistorialDeposito, Long> {
    List<HistorialDeposito> findByDeposito_IdDepositoOrderByFechaCambioAsc(Long idDeposito);
    List<HistorialDeposito> findByDeposito_IdDepositoIn(Collection<Long> depositoIds);
    List<HistorialDeposito> findByDeposito_IdDepositoIn(Collection<Long> depositoIds, Pageable pageable);
}
