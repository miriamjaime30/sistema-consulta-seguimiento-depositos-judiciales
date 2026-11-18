package pe.gob.pj.ayacucho.judicial.beneficiary.repository;

import pe.gob.pj.ayacucho.judicial.beneficiary.domain.Beneficiario;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface BeneficiarioRepository extends JpaRepository<Beneficiario, Long> {
    Optional<Beneficiario> findByDni(String dni);
    Optional<Beneficiario> findByIdUsuario(UUID idUsuario);
}
