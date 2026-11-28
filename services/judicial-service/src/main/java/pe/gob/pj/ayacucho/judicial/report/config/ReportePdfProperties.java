package pe.gob.pj.ayacucho.judicial.report.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.AssertTrue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@Validated
@ConfigurationProperties(prefix = "app.reportes.pdf")
public class ReportePdfProperties {
    @Min(1) @Max(5000)
    private int maxRegistros = 500;
    @Min(1) @Max(20000)
    private int maxCandidatos = 2500;
    @Min(1) @Max(100000)
    private int maxEvidenciasRelacionadas = 25000;
    @Min(1024) @Max(52428800)
    private int maxBytes = 10485760;
    @Min(1) @Max(16)
    private int maxGeneracionesConcurrentes = 2;

    public int getMaxRegistros() { return maxRegistros; }
    public void setMaxRegistros(int value) { maxRegistros = value; }
    public int getMaxCandidatos() { return maxCandidatos; }
    public void setMaxCandidatos(int value) { maxCandidatos = value; }
    public int getMaxEvidenciasRelacionadas() { return maxEvidenciasRelacionadas; }
    public void setMaxEvidenciasRelacionadas(int value) { maxEvidenciasRelacionadas = value; }
    public int getMaxBytes() { return maxBytes; }
    public void setMaxBytes(int value) { maxBytes = value; }
    public int getMaxGeneracionesConcurrentes() { return maxGeneracionesConcurrentes; }
    public void setMaxGeneracionesConcurrentes(int value) { maxGeneracionesConcurrentes = value; }

    @AssertTrue(message = "max-candidatos debe ser mayor o igual que max-registros")
    public boolean isCandidateLimitAtLeastRecordLimit() {
        return maxCandidatos >= maxRegistros;
    }
}
