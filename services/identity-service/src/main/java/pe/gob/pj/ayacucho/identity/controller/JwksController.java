package pe.gob.pj.ayacucho.identity.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.gob.pj.ayacucho.identity.security.RsaKeyProvider;

import java.util.Map;
import java.util.Objects;

/**
 * Controlador REST que expone el conjunto de claves públicas JWKS (RFC 7517)
 * para la verificación local y descentralizada de Access Tokens JWT (RS256) (RF-06, CA-06.1, DT-07).
 *
 * <p>Responsabilidades:
 * <ul>
 *   <li>Exponer exclusivamente {@code GET /.well-known/jwks.json}.</li>
 *   <li>Delegar en {@link RsaKeyProvider#getPublicJwkSet()} para la obtención de claves públicas vigentes.</li>
 *   <li>Serializar el conjunto público conforme al estándar RFC 7517 mediante {@code JWKSet.toJSONObject()}.</li>
 *   <li>Responder con HTTP 200 y {@code Content-Type: application/json}.</li>
 * </ul>
 */
@RestController
public class JwksController {

    private final RsaKeyProvider rsaKeyProvider;

    public JwksController(RsaKeyProvider rsaKeyProvider) {
        this.rsaKeyProvider = Objects.requireNonNull(rsaKeyProvider, "rsaKeyProvider no puede ser nulo");
    }

    /**
     * Endpoint público que retorna el JWK Set conteniendo la clave RSA activa
     * y las claves retiradas que permanezcan en período de gracia (OBS-05, CA-06.1, CA-06.2).
     *
     * @return representación JSON del JWK Set (RFC 7517)
     */
    @GetMapping(value = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> getJwks() {
        return ResponseEntity.ok(rsaKeyProvider.getPublicJwkSet().toJSONObject());
    }
}
