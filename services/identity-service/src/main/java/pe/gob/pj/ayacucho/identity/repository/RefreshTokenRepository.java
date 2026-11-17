package pe.gob.pj.ayacucho.identity.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import pe.gob.pj.ayacucho.identity.domain.RefreshToken;
import pe.gob.pj.ayacucho.identity.domain.Usuario;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repositorio Spring Data JPA para la entidad 'RefreshToken'.
 * Conforme a TASK-ID-05, DT-07 y RNF-SEC-04.
 */
@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    List<RefreshToken> findByUsuario(Usuario usuario);

    List<RefreshToken> findByUsuario_IdUsuario(UUID idUsuario);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE RefreshToken r SET r.revocado = true WHERE r.usuario = :usuario AND r.revocado = false")
    int revokeAllActiveTokensByUsuario(@Param("usuario") Usuario usuario);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE RefreshToken r SET r.revocado = true WHERE r.usuario.idUsuario = :idUsuario AND r.revocado = false")
    int revokeAllActiveTokensByUsuarioId(@Param("idUsuario") UUID idUsuario);
}
