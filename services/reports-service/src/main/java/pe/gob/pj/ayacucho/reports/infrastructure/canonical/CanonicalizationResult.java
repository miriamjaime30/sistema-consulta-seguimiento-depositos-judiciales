package pe.gob.pj.ayacucho.reports.infrastructure.canonical;

import java.util.Arrays;
import java.util.Objects;

/**
 * Resultado inmutable del proceso de canonización criptográfica RFC 8785 (JCS).
 * Contiene la representación en caracteres canónicos, la secuencia de bytes UTF-8,
 * la longitud exacta y el digest hexadecimal SHA-256.
 */
public final class CanonicalizationResult {

    private final String canonicalString;
    private final byte[] canonicalBytes;
    private final int byteLength;
    private final String sha256Hex;

    public CanonicalizationResult(String canonicalString, byte[] canonicalBytes, String sha256Hex) {
        this.canonicalString = Objects.requireNonNull(canonicalString, "canonicalString no puede ser nulo");
        this.canonicalBytes = Objects.requireNonNull(canonicalBytes, "canonicalBytes no puede ser nulo");
        this.byteLength = canonicalBytes.length;
        this.sha256Hex = Objects.requireNonNull(sha256Hex, "sha256Hex no puede ser nulo");
    }

    public String getCanonicalString() {
        return canonicalString;
    }

    public byte[] getCanonicalBytes() {
        return Arrays.copyOf(canonicalBytes, canonicalBytes.length);
    }

    public int getByteLength() {
        return byteLength;
    }

    public String getSha256Hex() {
        return sha256Hex;
    }

    @Override
    public String toString() {
        return "CanonicalizationResult{" +
                "byteLength=" + byteLength +
                ", sha256Hex='" + sha256Hex + '\'' +
                '}';
    }
}
