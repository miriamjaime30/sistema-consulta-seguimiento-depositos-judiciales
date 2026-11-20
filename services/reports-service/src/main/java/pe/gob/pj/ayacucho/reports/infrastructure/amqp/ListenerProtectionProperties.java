package pe.gob.pj.ayacucho.reports.infrastructure.amqp;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Propiedades de configuración para la protección del listener AMQP
 * ante indisponibilidad transitoria de PostgreSQL en TX-1.
 */
@Component
@ConfigurationProperties(prefix = "app.rabbitmq.listener.protection")
public class ListenerProtectionProperties {

    private boolean enabled = true;
    private long initialIntervalMs = 1000L;
    private double multiplier = 2.0;
    private long maxIntervalMs = 30000L;
    private double jitterRatio = 0.2;
    private long pingTimeoutMs = 2000L;

    @PostConstruct
    public void validateProperties() {
        if (initialIntervalMs < 50L) {
            initialIntervalMs = 50L;
        }
        if (multiplier < 1.0) {
            multiplier = 1.0;
        }
        if (maxIntervalMs < initialIntervalMs) {
            maxIntervalMs = initialIntervalMs;
        }
        if (jitterRatio < 0.0) {
            jitterRatio = 0.0;
        } else if (jitterRatio > 0.5) {
            jitterRatio = 0.5;
        }
        if (pingTimeoutMs < 200L) {
            pingTimeoutMs = 200L;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public long getInitialIntervalMs() {
        return initialIntervalMs;
    }

    public void setInitialIntervalMs(long initialIntervalMs) {
        this.initialIntervalMs = initialIntervalMs;
    }

    public double getMultiplier() {
        return multiplier;
    }

    public void setMultiplier(double multiplier) {
        this.multiplier = multiplier;
    }

    public long getMaxIntervalMs() {
        return maxIntervalMs;
    }

    public void setMaxIntervalMs(long maxIntervalMs) {
        this.maxIntervalMs = maxIntervalMs;
    }

    public double getJitterRatio() {
        return jitterRatio;
    }

    public void setJitterRatio(double jitterRatio) {
        this.jitterRatio = jitterRatio;
    }

    public long getPingTimeoutMs() {
        return pingTimeoutMs;
    }

    public void setPingTimeoutMs(long pingTimeoutMs) {
        this.pingTimeoutMs = pingTimeoutMs;
    }
}
