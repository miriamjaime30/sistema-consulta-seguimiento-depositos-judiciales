package pe.gob.pj.ayacucho.judicial.report.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pe.gob.pj.ayacucho.judicial.report.domain.AuditoriaReporteDescarga;

import java.time.Instant;
import java.util.UUID;

@Repository
public interface AuditoriaReporteDescargaRepository extends JpaRepository<AuditoriaReporteDescarga, Long> {

    /**
     * Inserción nativa append-only sin cláusula RETURNING para respetar el permiso
     * estricto INSERT-only del rol runtime {@code judicial_app} (V12).
     * Incluye {@code @Transactional} para garantizar transacción incluso ante
     * autoinvocación desde el servicio de reportes.
     */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO auditoria_reporte_descarga
                (id_usuario, tipo_reporte, sha256_hash, resultado, total_registros,
                 id_expediente, fecha_descarga, direccion_ip, user_agent)
            VALUES
                (:idUsuario, :tipoReporte, :sha256Hash, :resultado, :totalRegistros,
                 :idExpediente, :fechaDescarga, :direccionIp, :userAgent)
            """, nativeQuery = true)
    void insertarAppendOnly(
            @Param("idUsuario") UUID idUsuario,
            @Param("tipoReporte") String tipoReporte,
            @Param("sha256Hash") String sha256Hash,
            @Param("resultado") String resultado,
            @Param("totalRegistros") Integer totalRegistros,
            @Param("idExpediente") Long idExpediente,
            @Param("fechaDescarga") Instant fechaDescarga,
            @Param("direccionIp") String direccionIp,
            @Param("userAgent") String userAgent
    );
}
