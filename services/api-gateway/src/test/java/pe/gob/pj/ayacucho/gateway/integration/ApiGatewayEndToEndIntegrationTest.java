package pe.gob.pj.ayacucho.gateway.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import pe.gob.pj.ayacucho.gateway.filter.CorrelationIdGlobalFilter;

import java.io.IOException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TASK-INT-07: Prueba de Integración Funcional End-to-End mediante API Gateway.
 *
 * Valida el recorrido HTTP completo:
 * 1. Autenticación en identity-service mediante POST /api/v1/auth/login vía API Gateway.
 * 2. Emisión de JWT RS256 con UUID como 'sub', roles canónicos y permisos granulares.
 * 3. Validación criptográfica en API Gateway mediante JWKS (/.well-known/jwks.json).
 * 4. Enrutamiento y propagación verbatim de Authorization: Bearer <token> hacia judicial-service y reports-service.
 * 5. Control de acceso RBAC granular:
 *    - Personal judicial (con REPORTE_CONSULTAR) accede a expedientes y reportes timeline/resumen.
 *    - Administrador (sin REPORTE_CONSULTAR) es denegado con HTTP 403 en timeline/resumen.
 *    - Administrador accede a diagnóstico operacional (event status y métricas de anomalías).
 *    - Personal judicial es denegado con HTTP 403 en diagnóstico operacional.
 * 6. Manejo integral de errores en formato RFC 7807 (Problem Details):
 *    - 401 Unauthorized (token ausente, inválido, expirado, firma incorrecta, emisor incorrecto).
 *    - 403 Forbidden (usuario autenticado sin permisos suficientes).
 *    - 404 Not Found (recurso inexistente).
 *    - 400 Bad Request (parámetros de entrada inválidos).
 * 7. Trazabilidad transversal con Correlation ID (X-Correlation-Id).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class ApiGatewayEndToEndIntegrationTest {

    private static final String ISSUER = "https://pj.ayacucho.gob.pe/identity";
    private static final String KEY_ID = "identity-2026-v1";

    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    // Identidades sintéticas para prueba
    public static final UUID JUDICIAL_USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    public static final String JUDICIAL_USERNAME = "operador.judicial";
    public static final String JUDICIAL_PASSWORD = "PasswordSeguro2026!";

    public static final UUID ADMIN_USER_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    public static final String ADMIN_USERNAME = "admin.general";
    public static final String ADMIN_PASSWORD = "PasswordAdmin2026!";

    public static final UUID VALIDADOR_USER_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    public static final String VALIDADOR_USERNAME = "validador.judicial";
    public static final String VALIDADOR_PASSWORD = "PasswordValidador2026!";

    public static final UUID NO_PERM_USER_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    public static final String NO_PERM_USERNAME = "usuario.sinpermiso";
    public static final String NO_PERM_PASSWORD = "PasswordBasico2026!";

    private static final String JUDICIAL_REFRESH_TOKEN = "a".repeat(64);
    private static final String VALIDADOR_REFRESH_TOKEN = "b".repeat(64);
    private static final String ADMIN_REFRESH_TOKEN = "c".repeat(64);

    private static RSAKey rsaJwk;
    private static JWSSigner signer;
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private static MockWebServer identityServer;
    private static MockWebServer judicialServer;
    private static MockWebServer reportsServer;

    @Autowired
    private WebTestClient webTestClient;

    // Tokens reales obtenidos mediante flujo de login real
    private static String tokenPersonalJudicial;
    private static String tokenPersonalValidador;
    private static String tokenAdministrador;
    private static String tokenSinPermisos;

    @BeforeAll
    static void setUpAll() throws Exception {
        // 1. Generar par de claves RSA 2048 de identity-service
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        rsaJwk = new RSAKey.Builder((RSAPublicKey) kp.getPublic())
                .privateKey((RSAPrivateKey) kp.getPrivate())
                .keyID(KEY_ID)
                .build();
        signer = new RSASSASigner(rsaJwk);

        // 2. Servidor Mock para identity-service con endpoints reales
        identityServer = new MockWebServer();
        identityServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getPath();
                if (path == null) {
                    return new MockResponse().setResponseCode(404);
                }

                // Endpoint JWKS público
                if (path.contains("/.well-known/jwks.json")) {
                    JWKSet jwkSet = new JWKSet(rsaJwk.toPublicJWK());
                    try {
                        String jwkSetJson = objectMapper.writeValueAsString(jwkSet.toJSONObject());
                        return new MockResponse()
                                .setResponseCode(200)
                                .setHeader("Content-Type", "application/json")
                                .setBody(jwkSetJson);
                    } catch (Exception e) {
                        return new MockResponse().setResponseCode(500);
                    }
                }

                // Endpoint de Autenticación /login
                if (path.contains("/api/v1/auth/login") && "POST".equalsIgnoreCase(request.getMethod())) {
                    try {
                        String body = request.getBody().readUtf8();
                        @SuppressWarnings("unchecked")
                        Map<String, String> creds = objectMapper.readValue(body, Map.class);
                        String username = creds.get("username");
                        String password = creds.get("password");

                        if (JUDICIAL_USERNAME.equals(username) && JUDICIAL_PASSWORD.equals(password)) {
                            String jwt = buildJwt(JUDICIAL_USER_ID, JUDICIAL_USERNAME,
                                    List.of("PERSONAL_JUDICIAL"),
                                    List.of("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "REPORTE_CONSULTAR",
                                            "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_SOLICITAR"));
                            return loginSuccessResponse(jwt, JUDICIAL_REFRESH_TOKEN);
                        } else if (VALIDADOR_USERNAME.equals(username) && VALIDADOR_PASSWORD.equals(password)) {
                            String jwt = buildJwt(VALIDADOR_USER_ID, VALIDADOR_USERNAME,
                                    List.of("PERSONAL_VALIDADOR"),
                                    List.of("DEPOSITO_VALIDAR", "EXPEDIENTE_CONSULTAR", "REPORTE_CONSULTAR",
                                            "ASOCIACION_CONSULTAR", "ASOCIACION_REVOCAR_VALIDAR"));
                            return loginSuccessResponse(jwt, VALIDADOR_REFRESH_TOKEN);
                        } else if (ADMIN_USERNAME.equals(username) && ADMIN_PASSWORD.equals(password)) {
                            // ADMINISTRADOR: sin EXPEDIENTE_CONSULTAR ni REPORTE_CONSULTAR
                            String jwt = buildJwt(ADMIN_USER_ID, ADMIN_USERNAME,
                                    List.of("ADMINISTRADOR"),
                                    List.of("USUARIO_CREAR", "USUARIO_MODIFICAR"));
                            return loginSuccessResponse(jwt, ADMIN_REFRESH_TOKEN);
                        } else if (NO_PERM_USERNAME.equals(username) && NO_PERM_PASSWORD.equals(password)) {
                            String jwt = buildJwt(NO_PERM_USER_ID, NO_PERM_USERNAME, List.of(), List.of());
                            return loginSuccessResponse(jwt, "d".repeat(64));
                        } else {
                            // Credenciales inválidas -> HTTP 401 RFC 7807
                            return new MockResponse()
                                    .setResponseCode(401)
                                    .setHeader("Content-Type", "application/problem+json")
                                    .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/invalid-credentials\",\"title\":\"Credenciales inválidas\",\"status\":401,\"detail\":\"Nombre de usuario o contraseña incorrectos.\"}");
                        }
                    } catch (Exception e) {
                        return new MockResponse().setResponseCode(400);
                    }
                }

                // Endpoint autenticado /api/v1/auth/logout con verificación de propiedad del refresh token (§2.5)
                if (path.contains("/api/v1/auth/logout") && "POST".equalsIgnoreCase(request.getMethod())) {
                    String authHeader = request.getHeader("Authorization");
                    if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                        return new MockResponse().setResponseCode(401)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"status\":401,\"title\":\"No autenticado\"}");
                    }
                    JWTClaimsSet claims = parseClaims(authHeader.substring(7));
                    if (claims == null) {
                        return new MockResponse().setResponseCode(401);
                    }
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, String> payload = objectMapper.readValue(request.getBody().readUtf8(), Map.class);
                        String refreshToken = payload.get("refreshToken");
                        String actorSub = claims.getSubject();
                        String expectedOwner = switch (refreshToken == null ? "" : refreshToken) {
                            case String rt when rt.equals(JUDICIAL_REFRESH_TOKEN) -> JUDICIAL_USER_ID.toString();
                            case String rt when rt.equals(VALIDADOR_REFRESH_TOKEN) -> VALIDADOR_USER_ID.toString();
                            case String rt when rt.equals(ADMIN_REFRESH_TOKEN) -> ADMIN_USER_ID.toString();
                            default -> actorSub;
                        };
                        if (!expectedOwner.equals(actorSub)) {
                            return new MockResponse().setResponseCode(403)
                                    .setHeader("Content-Type", "application/problem+json")
                                    .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"No cuenta con los privilegios requeridos para revocar esta sesión.\"}");
                        }
                        return new MockResponse().setResponseCode(204);
                    } catch (Exception e) {
                        return new MockResponse().setResponseCode(400);
                    }
                }

                return new MockResponse().setResponseCode(404);
            }
        });
        identityServer.start();

        // 3. Servidor Mock para judicial-service con verificación de JWT y RBAC
        judicialServer = new MockWebServer();
        judicialServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getPath();
                if (path == null) return new MockResponse().setResponseCode(404);

                String authHeader = request.getHeader("Authorization");
                if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                    return new MockResponse().setResponseCode(401)
                            .setHeader("Content-Type", "application/problem+json")
                            .setBody("{\"status\":401,\"title\":\"No autorizado\"}");
                }

                String token = authHeader.substring(7);
                JWTClaimsSet claims = parseClaims(token);
                if (claims == null) {
                    return new MockResponse().setResponseCode(401);
                }

                @SuppressWarnings("unchecked")
                List<String> perms = (List<String>) claims.getClaim("authorities");
                boolean canConsultExpediente = perms != null && perms.contains("EXPEDIENTE_CONSULTAR");
                boolean canRegisterDeposito = perms != null && perms.contains("DEPOSITO_REGISTRAR");
                boolean canValidateDeposito = perms != null && perms.contains("DEPOSITO_VALIDAR");
                boolean canConsultAsociacion = perms != null && perms.contains("ASOCIACION_CONSULTAR");
                boolean canSolicitRevocarAsociacion = perms != null && perms.contains("ASOCIACION_REVOCAR_SOLICITAR");
                boolean canValidateRevocarAsociacion = perms != null && perms.contains("ASOCIACION_REVOCAR_VALIDAR");

                // GET /api/v1/expedientes/numero/{numero} o /api/v1/expedientes/{id} -> EXPEDIENTE_CONSULTAR
                if (path.startsWith("/api/v1/expedientes/") && "GET".equalsIgnoreCase(request.getMethod())) {
                    if (!canConsultExpediente) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso EXPEDIENTE_CONSULTAR requerido\"}");
                    }
                    String suffix = path.substring("/api/v1/expedientes/".length());
                    if ("999999".equals(suffix)) {
                        return new MockResponse().setResponseCode(404)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/expediente-not-found\",\"title\":\"Expediente no encontrado\",\"status\":404,\"detail\":\"El expediente con ID 999999 no existe.\"}");
                    }
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"id\":120501,\"numero\":\"00123-2024-0-0501-JR-CI-01\",\"estado\":\"EN_TRAMITE\",\"userId\":\"" + claims.getSubject() + "\"}");
                }

                // POST /api/v1/expedientes -> DEPOSITO_REGISTRAR (sin ADMINISTRADOR ni PERSONAL_VALIDADOR)
                if (path.equals("/api/v1/expedientes") && "POST".equalsIgnoreCase(request.getMethod())) {
                    if (!canRegisterDeposito) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso DEPOSITO_REGISTRAR requerido\"}");
                    }
                    return new MockResponse().setResponseCode(201)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"id\":120501,\"numero\":\"00123-2024-0-0501-JR-CI-01\",\"estado\":\"EN_TRAMITE\",\"registradoPor\":\"" + claims.getSubject() + "\"}");
                }

                // POST /api/v1/asociaciones/{idRelacion}/solicitudes-revocacion -> ASOCIACION_REVOCAR_SOLICITAR (cuatro ojos)
                if (path.matches("^/api/v1/asociaciones/\\d+/solicitudes-revocacion$") && "POST".equalsIgnoreCase(request.getMethod())) {
                    if (!canSolicitRevocarAsociacion) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso ASOCIACION_REVOCAR_SOLICITAR requerido\"}");
                    }
                    String idRel = path.replaceAll("^/api/v1/asociaciones/(\\d+)/solicitudes-revocacion$", "$1");
                    return new MockResponse().setResponseCode(201)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"idSolicitudCambio\":501,\"idRelacion\":" + idRel + ",\"tipoCambio\":\"REVOCACION_ASOCIACION\",\"estadoSolicitud\":\"PENDIENTE\",\"idUsuarioRegistra\":\"" + claims.getSubject() + "\"}");
                }

                // Endpoint legado retirado POST /api/v1/asociaciones/{idRelacion}/revocar -> 403 sin ASOCIACION_REVOCAR_SOLICITAR, 410 Gone con permiso
                if (path.matches("^/api/v1/asociaciones/\\d+/revocar$") && "POST".equalsIgnoreCase(request.getMethod())) {
                    if (!canSolicitRevocarAsociacion) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso ASOCIACION_REVOCAR_SOLICITAR requerido\"}");
                    }
                    return new MockResponse().setResponseCode(410)
                            .setHeader("Content-Type", "application/problem+json")
                            .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/endpoint-deprecated\",\"title\":\"Endpoint retirado\",\"status\":410,\"detail\":\"Revocación directa deshabilitada\"}");
                }

                // GET /api/v1/asociaciones/{idRelacion} -> ASOCIACION_CONSULTAR
                if (path.matches("^/api/v1/asociaciones/\\d+$") && "GET".equalsIgnoreCase(request.getMethod())) {
                    if (!canConsultAsociacion) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso ASOCIACION_CONSULTAR requerido\"}");
                    }
                    String idRel = path.replaceAll("^/api/v1/asociaciones/(\\d+)$", "$1");
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"idRelacion\":" + idRel + ",\"estadoAsociacion\":\"REVOCADO\",\"autorizado\":false}");
                }

                // GET /api/v1/solicitudes-cambio/pendientes y POST /api/v1/solicitudes-cambio/{id}/aprobar
                // Nota: solicitud 501 simula REVOCACION_ASOCIACION (ASOCIACION_REVOCAR_VALIDAR + cuatro ojos); otras IDs simulan DEPOSITO_VALIDAR
                String pathWithoutQuery = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
                if ((pathWithoutQuery.equals("/api/v1/solicitudes-cambio/pendientes") && "GET".equalsIgnoreCase(request.getMethod()))
                        || (pathWithoutQuery.matches("^/api/v1/solicitudes-cambio/\\d+/aprobar$") && "POST".equalsIgnoreCase(request.getMethod()))) {
                    boolean isRevocacionAsociacion = pathWithoutQuery.startsWith("/api/v1/solicitudes-cambio/501/");
                    if (isRevocacionAsociacion) {
                        if (!canValidateRevocarAsociacion) {
                            return new MockResponse().setResponseCode(403)
                                    .setHeader("Content-Type", "application/problem+json")
                                    .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso ASOCIACION_REVOCAR_VALIDAR requerido\"}");
                        }
                        if (JUDICIAL_USER_ID.toString().equals(claims.getSubject())) {
                            return new MockResponse().setResponseCode(422)
                                    .setHeader("Content-Type", "application/problem+json")
                                    .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/business-rule\",\"title\":\"Regla de negocio no cumplida\",\"status\":422,\"detail\":\"Cuatro ojos: solicitante y validador no pueden ser el mismo\"}");
                        }
                        return new MockResponse().setResponseCode(200)
                                .setHeader("Content-Type", "application/json")
                                .setBody("{\"idSolicitudCambio\":501,\"idRelacion\":15,\"tipoCambio\":\"REVOCACION_ASOCIACION\",\"estadoSolicitud\":\"APROBADA\",\"idUsuarioValida\":\"" + claims.getSubject() + "\"}");
                    }
                    if (!canValidateDeposito && !canValidateRevocarAsociacion) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso DEPOSITO_VALIDAR o ASOCIACION_REVOCAR_VALIDAR requerido\"}");
                    }
                    String body = pathWithoutQuery.equals("/api/v1/solicitudes-cambio/pendientes")
                            ? "{\"content\":[],\"page\":0,\"size\":20,\"totalElements\":0,\"totalPages\":0,\"first\":true,\"last\":true}"
                            : "{\"idSolicitud\":1,\"estado\":\"APROBADO\"}";
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody(body);
                }

                return new MockResponse().setResponseCode(404);
            }
        });
        judicialServer.start();

        // 4. Servidor Mock para reports-service con verificación de JWT y RBAC estricto
        reportsServer = new MockWebServer();
        reportsServer.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                String path = request.getPath();
                if (path == null) return new MockResponse().setResponseCode(404);

                String authHeader = request.getHeader("Authorization");
                if (authHeader == null || !authHeader.startsWith("Bearer ")) {
                    return new MockResponse().setResponseCode(401)
                            .setHeader("Content-Type", "application/problem+json")
                            .setBody("{\"status\":401,\"title\":\"No autenticado\"}");
                }

                String token = authHeader.substring(7);
                JWTClaimsSet claims = parseClaims(token);
                if (claims == null) {
                    return new MockResponse().setResponseCode(401);
                }

                @SuppressWarnings("unchecked")
                List<String> roles = (List<String>) claims.getClaim("roles");
                @SuppressWarnings("unchecked")
                List<String> perms = (List<String>) claims.getClaim("authorities");

                boolean hasReporteConsultar = perms != null && perms.contains("REPORTE_CONSULTAR");
                boolean isAdmin = roles != null && roles.contains("ADMINISTRADOR");

                // Endpoint 1: GET /api/v1/reports/expedientes/{id}/timeline
                if (path.matches("^/api/v1/reports/expedientes/([^/]+)/timeline$")) {
                    if (!hasReporteConsultar) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso REPORTE_CONSULTAR requerido\"}");
                    }
                    String idStr = path.replaceAll("^/api/v1/reports/expedientes/([^/]+)/timeline$", "$1");
                    long id;
                    try {
                        id = Long.parseLong(idStr);
                    } catch (NumberFormatException e) {
                        id = -1;
                    }
                    if (id <= 0) {
                        return new MockResponse().setResponseCode(400)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/bad-request\",\"title\":\"Solicitud inválida\",\"status\":400,\"detail\":\"El identificador debe ser mayor a cero\"}");
                    }
                    if (id == 999999L) {
                        return new MockResponse().setResponseCode(404)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/historial-no-disponible\",\"title\":\"Historial no disponible\",\"status\":404,\"detail\":\"No se encontró historial disponible para el expediente con ID 999999\"}");
                    }
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"expedienteId\":" + id + ",\"numeroExpediente\":\"00123-2024-0-0501-JR-CI-01\",\"totalVersiones\":2,\"historialCompleto\":true}");
                }

                // Endpoint 2: GET /api/v1/reports/expedientes/{id}/resumen
                if (path.matches("^/api/v1/reports/expedientes/([^/]+)/resumen$")) {
                    if (!hasReporteConsultar) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Permiso REPORTE_CONSULTAR requerido\"}");
                    }
                    String idStr = path.replaceAll("^/api/v1/reports/expedientes/([^/]+)/resumen$", "$1");
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"expedienteId\":" + idStr + ",\"numeroExpediente\":\"00123-2024-0-0501-JR-CI-01\",\"estadoActual\":\"EN_TRAMITE\",\"ultimaVersion\":2,\"esHistorialCompleto\":true}");
                }

                // Endpoint 3: GET /api/v1/reports/events/{eventId}/status
                if (path.matches("^/api/v1/reports/events/([^/]+)/status$")) {
                    if (!isAdmin) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Rol ADMINISTRADOR requerido\"}");
                    }
                    String eventId = path.replaceAll("^/api/v1/reports/events/([^/]+)/status$", "$1");
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"eventId\":\"" + eventId + "\",\"estadoInbox\":\"PROCESADO\",\"poseeAnomalia\":false}");
                }

                // Endpoint 4: GET /api/v1/reports/anomalies/metrics
                if (path.equals("/api/v1/reports/anomalies/metrics")) {
                    if (!isAdmin) {
                        return new MockResponse().setResponseCode(403)
                                .setHeader("Content-Type", "application/problem+json")
                                .setBody("{\"type\":\"https://pj.ayacucho.gob.pe/errors/forbidden\",\"title\":\"Acceso denegado\",\"status\":403,\"detail\":\"Rol ADMINISTRADOR requerido\"}");
                    }
                    return new MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json")
                            .setBody("{\"totalAnomalias\":0,\"anomaliasCriticas\":0,\"totalDuplicados\":1}");
                }

                return new MockResponse().setResponseCode(404);
            }
        });
        reportsServer.start();
    }

    @AfterAll
    static void tearDownAll() {
        if (identityServer != null) {
            try { identityServer.shutdown(); } catch (Exception ignored) {}
        }
        if (judicialServer != null) {
            try { judicialServer.shutdown(); } catch (Exception ignored) {}
        }
        if (reportsServer != null) {
            try { reportsServer.shutdown(); } catch (Exception ignored) {}
        }
    }

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_SERVICE_URL", () -> "http://localhost:" + identityServer.getPort());
        registry.add("JUDICIAL_SERVICE_URL", () -> "http://localhost:" + judicialServer.getPort());
        registry.add("REPORTS_SERVICE_URL", () -> "http://localhost:" + reportsServer.getPort());
        registry.add("JWKS_URI", () -> "http://localhost:" + identityServer.getPort() + "/.well-known/jwks.json");
        registry.add("JWT_ISSUER_URI", () -> ISSUER);
        registry.add("CORS_ALLOWED_ORIGINS", () -> "http://localhost:3000,http://localhost:5173");
        registry.add("GATEWAY_CONNECT_TIMEOUT_MS", () -> "2000");
        registry.add("GATEWAY_RESPONSE_TIMEOUT", () -> "2s");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FASE 1: Autenticación Real End-to-End mediante API Gateway
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(1)
    @DisplayName("01. Login de PERSONAL_JUDICIAL vía API Gateway: emite JWT RS256 con UUID sub y claims canónicos")
    void test01_loginPersonalJudicialViaGateway() {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}",
                JUDICIAL_USERNAME, JUDICIAL_PASSWORD);

        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.accessToken").isNotEmpty()
                .jsonPath("$.tokenType").isEqualTo("Bearer")
                .jsonPath("$.expiresIn").isEqualTo(900)
                .consumeWith(result -> {
                    try {
                        String respJson = new String(result.getResponseBody());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> map = objectMapper.readValue(respJson, Map.class);
                        tokenPersonalJudicial = (String) map.get("accessToken");
                        assertThat(tokenPersonalJudicial).isNotNull();

                        // Verificar decodificación de claims del token emitido
                        JWTClaimsSet claims = parseClaims(tokenPersonalJudicial);
                        assertThat(claims).isNotNull();
                        assertThat(claims.getSubject()).isEqualTo(JUDICIAL_USER_ID.toString());
                        assertThat(UUID_PATTERN.matcher(claims.getSubject()).matches()).isTrue();
                        assertThat(claims.getStringClaim("username")).isEqualTo(JUDICIAL_USERNAME);
                        assertThat(claims.getIssuer()).isEqualTo(ISSUER);
                        @SuppressWarnings("unchecked")
                        List<String> roles = (List<String>) claims.getClaim("roles");
                        assertThat(roles).contains("PERSONAL_JUDICIAL");
                        @SuppressWarnings("unchecked")
                        List<String> perms = (List<String>) claims.getClaim("authorities");
                        assertThat(perms).contains("DEPOSITO_REGISTRAR", "EXPEDIENTE_CONSULTAR", "REPORTE_CONSULTAR");
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Test
    @Order(2)
    @DisplayName("02. Login de ADMINISTRADOR vía API Gateway: emite JWT con roles pero SIN REPORTE_CONSULTAR")
    void test02_loginAdministradorViaGateway() {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}",
                ADMIN_USERNAME, ADMIN_PASSWORD);

        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.accessToken").isNotEmpty()
                .consumeWith(result -> {
                    try {
                        String respJson = new String(result.getResponseBody());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> map = objectMapper.readValue(respJson, Map.class);
                        tokenAdministrador = (String) map.get("accessToken");

                        JWTClaimsSet claims = parseClaims(tokenAdministrador);
                        assertThat(claims).isNotNull();
                        assertThat(claims.getSubject()).isEqualTo(ADMIN_USER_ID.toString());
                        @SuppressWarnings("unchecked")
                        List<String> roles = (List<String>) claims.getClaim("roles");
                        assertThat(roles).contains("ADMINISTRADOR");
                        @SuppressWarnings("unchecked")
                        List<String> perms = (List<String>) claims.getClaim("authorities");
                        assertThat(perms).doesNotContain("REPORTE_CONSULTAR");
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Test
    @Order(3)
    @DisplayName("03. Login de usuario sin permisos vía API Gateway")
    void test03_loginUsuarioSinPermisosViaGateway() {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}",
                NO_PERM_USERNAME, NO_PERM_PASSWORD);

        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.accessToken").isNotEmpty()
                .consumeWith(result -> {
                    try {
                        String respJson = new String(result.getResponseBody());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> map = objectMapper.readValue(respJson, Map.class);
                        tokenSinPermisos = (String) map.get("accessToken");
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Test
    @Order(4)
    @DisplayName("04. Login con credenciales inválidas vía API Gateway retorna 401 RFC 7807")
    void test04_loginCredencialesInvalidasRetorna401() {
        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"operador.judicial\",\"password\":\"clave_erronea_123\"}")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("Credenciales inválidas");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FASE 2: Integración con judicial-service mediante API Gateway
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(5)
    @DisplayName("05. Consulta de expediente con JWT válido: Gateway enruta, propaga token y extrae UUID")
    void test05_consultarExpedienteConJwtValido() {
        webTestClient.get()
                .uri("/api/v1/expedientes/120501")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.id").isEqualTo(120501)
                .jsonPath("$.numero").isEqualTo("00123-2024-0-0501-JR-CI-01")
                .jsonPath("$.userId").isEqualTo(JUDICIAL_USER_ID.toString());
    }

    @Test
    @Order(6)
    @DisplayName("06. Consulta de expediente inexistente (999999) vía Gateway retorna 404 RFC 7807")
    void test06_consultarExpedienteInexistenteRetorna404() {
        webTestClient.get()
                .uri("/api/v1/expedientes/999999")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404)
                .jsonPath("$.title").isEqualTo("Expediente no encontrado");
    }

    @Test
    @Order(7)
    @DisplayName("07. Usuario sin rol judicial es rechazado con 403 Forbidden al consultar expedientes")
    void test07_usuarioSinRolRechazadoCon403() {
        webTestClient.get()
                .uri("/api/v1/expedientes/120501")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenSinPermisos)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.title").isEqualTo("Acceso denegado");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FASE 3: Integración con reports-service mediante API Gateway
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(8)
    @DisplayName("08. Endpoint 1: PERSONAL_JUDICIAL consulta timeline exitosamente vía Gateway (200 OK)")
    void test08_timelineConPermisoReporteConsultar() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.expedienteId").isEqualTo(120501)
                .jsonPath("$.totalVersiones").isEqualTo(2)
                .jsonPath("$.historialCompleto").isEqualTo(true);
    }

    @Test
    @Order(9)
    @DisplayName("09. Endpoint 2: PERSONAL_JUDICIAL consulta resumen exitosamente vía Gateway (200 OK)")
    void test09_resumenConPermisoReporteConsultar() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/resumen")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.expedienteId").isEqualTo(120501)
                .jsonPath("$.estadoActual").isEqualTo("EN_TRAMITE")
                .jsonPath("$.esHistorialCompleto").isEqualTo(true);
    }

    @Test
    @Order(10)
    @DisplayName("10. ADMINISTRADOR es bloqueado con 403 en timeline (demuestra que sin REPORTE_CONSULTAR no accede)")
    void test10_administradorSinReporteConsultarBloqueadoEnTimeline403() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.title").isEqualTo("Acceso denegado")
                .jsonPath("$.detail").isEqualTo("Permiso REPORTE_CONSULTAR requerido");
    }

    @Test
    @Order(11)
    @DisplayName("11. ADMINISTRADOR es bloqueado con 403 en resumen (demuestra que sin REPORTE_CONSULTAR no accede)")
    void test11_administradorSinReporteConsultarBloqueadoEnResumen403() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/resumen")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.detail").isEqualTo("Permiso REPORTE_CONSULTAR requerido");
    }

    @Test
    @Order(12)
    @DisplayName("12. Endpoint 3: ADMINISTRADOR consulta estado de evento exitosamente vía Gateway (200 OK)")
    void test12_administradorConsultaEstadoEventoExitosamente() {
        UUID eventId = UUID.randomUUID();
        webTestClient.get()
                .uri("/api/v1/reports/events/" + eventId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.eventId").isEqualTo(eventId.toString())
                .jsonPath("$.estadoInbox").isEqualTo("PROCESADO")
                .jsonPath("$.poseeAnomalia").isEqualTo(false);
    }

    @Test
    @Order(13)
    @DisplayName("13. Endpoint 4: ADMINISTRADOR consulta métricas de anomalías exitosamente vía Gateway (200 OK)")
    void test13_administradorConsultaMetricasAnomaliasExitosamente() {
        webTestClient.get()
                .uri("/api/v1/reports/anomalies/metrics")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.totalAnomalias").isEqualTo(0)
                .jsonPath("$.totalDuplicados").isEqualTo(1);
    }

    @Test
    @Order(14)
    @DisplayName("14. PERSONAL_JUDICIAL es bloqueado con 403 en estado de evento (requiere ADMINISTRADOR)")
    void test14_personalJudicialBloqueadoEnEstadoEvento403() {
        UUID eventId = UUID.randomUUID();
        webTestClient.get()
                .uri("/api/v1/reports/events/" + eventId + "/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.detail").isEqualTo("Rol ADMINISTRADOR requerido");
    }

    @Test
    @Order(15)
    @DisplayName("15. PERSONAL_JUDICIAL es bloqueado con 403 en métricas de anomalías (requiere ADMINISTRADOR)")
    void test15_personalJudicialBloqueadoEnMetricas403() {
        webTestClient.get()
                .uri("/api/v1/reports/anomalies/metrics")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.detail").isEqualTo("Rol ADMINISTRADOR requerido");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FASE 4: Casos de Error, Seguridad y Validación de Parámetros
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(16)
    @DisplayName("16. Solicitud protegida sin token retorna 401 Unauthorized en formato RFC 7807")
    void test16_solicitudSinTokenRetorna401() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader().exists(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401)
                .jsonPath("$.title").isEqualTo("No autorizado");
    }

    @Test
    @Order(17)
    @DisplayName("17. Solicitud con token de firma inválida retorna 401 Unauthorized RFC 7807")
    void test17_tokenFirmaInvalidaRetorna401() throws Exception {
        // Generar token con clave foránea no registrada en JWKS
        KeyPairGenerator kpg2 = KeyPairGenerator.getInstance("RSA");
        kpg2.initialize(2048);
        KeyPair kp2 = kpg2.generateKeyPair();
        JWSSigner foreignSigner = new RSASSASigner(kp2.getPrivate());

        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(JUDICIAL_USER_ID.toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(900)))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("fake-key").build(), claims);
        jwt.sign(foreignSigner);
        String forgedToken = jwt.serialize();

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);
    }

    @Test
    @Order(18)
    @DisplayName("18. Solicitud con token expirado retorna 401 Unauthorized RFC 7807")
    void test18_tokenExpiradoRetorna401() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(JUDICIAL_USER_ID.toString())
                .issueTime(Date.from(past.minusSeconds(900)))
                .expirationTime(Date.from(past))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
        jwt.sign(signer);
        String expiredToken = jwt.serialize();

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);
    }

    @Test
    @Order(19)
    @DisplayName("19. Solicitud con emisor inválido retorna 401 Unauthorized RFC 7807")
    void test19_tokenEmisorInvalidoRetorna401() throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer("https://emisor-no-confiable.org/auth")
                .subject(JUDICIAL_USER_ID.toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(900)))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), claims);
        jwt.sign(signer);
        String wrongIssuerToken = jwt.serialize();

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuerToken)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);
    }

    @Test
    @Order(20)
    @DisplayName("20. Parámetro expedienteId menor o igual a 0 retorna 400 Bad Request RFC 7807")
    void test20_parametroInvalidoRetorna400() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/0/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isBadRequest()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(400)
                .jsonPath("$.title").isEqualTo("Solicitud inválida");
    }

    @Test
    @Order(21)
    @DisplayName("21. Expediente inexistente en reports-service retorna 404 Not Found RFC 7807")
    void test21_expedienteSinHistorialRetorna404() {
        webTestClient.get()
                .uri("/api/v1/reports/expedientes/999999/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(404)
                .jsonPath("$.title").isEqualTo("Historial no disponible");
    }

    @Test
    @Order(22)
    @DisplayName("22. Correlation ID provisto por el cliente se propaga y retorna intacto en cabeceras HTTP")
    void test22_correlationIdPreservado() {
        String customCorrelationId = "test-e2e-correlation-123456789";

        webTestClient.get()
                .uri("/api/v1/expedientes/120501")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customCorrelationId)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, customCorrelationId);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FASE 5: Alineación RBAC TASK-RBAC-02 y Logout Autenticado (§2.5)
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    @Order(23)
    @DisplayName("23. Login de PERSONAL_VALIDADOR vía API Gateway emite authorities de validación y consulta")
    void test23_loginPersonalValidadorViaGateway() {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}",
                VALIDADOR_USERNAME, VALIDADOR_PASSWORD);

        webTestClient.post()
                .uri("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.accessToken").isNotEmpty()
                .consumeWith(result -> {
                    try {
                        String respJson = new String(result.getResponseBody());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> map = objectMapper.readValue(respJson, Map.class);
                        tokenPersonalValidador = (String) map.get("accessToken");
                        JWTClaimsSet claims = parseClaims(tokenPersonalValidador);
                        assertThat(claims).isNotNull();
                        assertThat(claims.getSubject()).isEqualTo(VALIDADOR_USER_ID.toString());
                        @SuppressWarnings("unchecked")
                        List<String> perms = (List<String>) claims.getClaim("authorities");
                        assertThat(perms).containsExactlyInAnyOrder(
                                "DEPOSITO_VALIDAR",
                                "EXPEDIENTE_CONSULTAR",
                                "REPORTE_CONSULTAR",
                                "ASOCIACION_CONSULTAR",
                                "ASOCIACION_REVOCAR_VALIDAR");
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Test
    @Order(24)
    @DisplayName("24. ADMINISTRADOR recibe HTTP 403 en endpoints judiciales (sin EXPEDIENTE_CONSULTAR, DEPOSITO_REGISTRAR ni DEPOSITO_VALIDAR)")
    void test24_administradorDenegadoEnJudicialViaGateway() {
        webTestClient.get()
                .uri("/api/v1/expedientes/120501")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.title").isEqualTo("Acceso denegado");

        webTestClient.post()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"numeroExpediente\":\"00347-2024-0-AYAC-JR-FA-01\"}")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get()
                .uri("/api/v1/solicitudes-cambio/pendientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    @Order(25)
    @DisplayName("25. PERSONAL_VALIDADOR consulta expedientes/pendientes/timeline, aprueba solicitud y recibe 403 en alta y métricas")
    void test25_personalValidadorRbacViaGateway() {
        webTestClient.get()
                .uri("/api/v1/expedientes/120501")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk();

        webTestClient.get()
                .uri("/api/v1/solicitudes-cambio/pendientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content").isArray()
                .jsonPath("$.page").isEqualTo(0)
                .jsonPath("$.size").isEqualTo(20)
                .jsonPath("$.totalElements").isEqualTo(0)
                .jsonPath("$.totalPages").isEqualTo(0)
                .jsonPath("$.first").isEqualTo(true)
                .jsonPath("$.last").isEqualTo(true);

        webTestClient.post()
                .uri("/api/v1/solicitudes-cambio/1/aprobar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk();

        webTestClient.get()
                .uri("/api/v1/reports/expedientes/120501/timeline")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk();

        webTestClient.post()
                .uri("/api/v1/expedientes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"numeroExpediente\":\"00347-2024-0-AYAC-JR-FA-01\"}")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.get()
                .uri("/api/v1/reports/anomalies/metrics")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    @Order(26)
    @DisplayName("26. POST /api/v1/auth/logout sin token o con JWT expirado retorna 401 en el API Gateway (§2.5)")
    void test26_logoutSinTokenOExpiradoRetorna401EnGateway() throws Exception {
        String body = "{\"refreshToken\":\"" + JUDICIAL_REFRESH_TOKEN + "\"}";

        webTestClient.post()
                .uri("/api/v1/auth/logout")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);

        Instant past = Instant.now().minusSeconds(3600);
        JWTClaimsSet expiredClaims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(JUDICIAL_USER_ID.toString())
                .issueTime(Date.from(past.minusSeconds(900)))
                .expirationTime(Date.from(past))
                .jwtID(UUID.randomUUID().toString())
                .build();
        SignedJWT expiredJwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(), expiredClaims);
        expiredJwt.sign(signer);

        webTestClient.post()
                .uri("/api/v1/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt.serialize())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(401);
    }

    @Test
    @Order(27)
    @DisplayName("27. POST /api/v1/auth/logout sobre refreshToken de otro usuario retorna 403 vía Gateway (§2.5)")
    void test27_logoutTokenAjenoRetorna403EnGateway() {
        webTestClient.post()
                .uri("/api/v1/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"refreshToken\":\"" + JUDICIAL_REFRESH_TOKEN + "\"}")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status").isEqualTo(403)
                .jsonPath("$.title").isEqualTo("Acceso denegado");
    }

    @Test
    @Order(28)
    @DisplayName("28. POST /api/v1/auth/logout con JWT válido y refreshToken propio retorna 204 No Content vía Gateway (§2.5)")
    void test28_logoutPropioAutenticadoRetorna204EnGateway() {
        webTestClient.post()
                .uri("/api/v1/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"refreshToken\":\"" + JUDICIAL_REFRESH_TOKEN + "\"}")
                .exchange()
                .expectStatus().isNoContent();
    }

    @Test
    @Order(29)
    @DisplayName("29. Revocación de asociaciones en cuatro ojos vía Gateway: separa solicitar/validar y bloquea a ADMINISTRADOR (TASK-RBAC-04)")
    void test29_revocacionAsociacionesCuatroOjosYSegregacionGateway() throws Exception {
        // 1. ADMINISTRADOR recibe 403 tanto en /revocar legado como en /solicitudes-revocacion y /aprobar
        webTestClient.post()
                .uri("/api/v1/asociaciones/15/revocar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"motivo\":\"Intento admin\"}")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.post()
                .uri("/api/v1/asociaciones/15/solicitudes-revocacion")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAdministrador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"motivo\":\"Intento admin\"}")
                .exchange()
                .expectStatus().isForbidden();

        // 2. PERSONAL_JUDICIAL solicita revocación cuatro ojos -> 201 Created; legado /revocar -> 410 Gone; intentar aprobar -> 403
        webTestClient.post()
                .uri("/api/v1/asociaciones/15/solicitudes-revocacion")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"motivo\":\"Resolución 09-2026\"}")
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.estadoSolicitud").isEqualTo("PENDIENTE")
                .jsonPath("$.tipoCambio").isEqualTo("REVOCACION_ASOCIACION")
                .jsonPath("$.idUsuarioRegistra").isEqualTo(JUDICIAL_USER_ID.toString());

        webTestClient.post()
                .uri("/api/v1/asociaciones/15/revocar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"motivo\":\"Bypass\"}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.GONE);

        webTestClient.post()
                .uri("/api/v1/solicitudes-cambio/501/aprobar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalJudicial)
                .exchange()
                .expectStatus().isForbidden();

        // 3. Token con solo DEPOSITO_VALIDAR (sin ASOCIACION_REVOCAR_VALIDAR) recibe 403 en solicitud 501
        String soloDepositoVal = buildJwt(VALIDADOR_USER_ID, "solo.dep.val",
                List.of("PERSONAL_VALIDADOR"), List.of("DEPOSITO_VALIDAR"));
        webTestClient.post()
                .uri("/api/v1/solicitudes-cambio/501/aprobar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + soloDepositoVal)
                .exchange()
                .expectStatus().isForbidden();

        // 4. PERSONAL_VALIDADOR no puede solicitar revocación (403) pero aprueba la solicitud ajena (200) y consulta estado REVOCADO
        webTestClient.post()
                .uri("/api/v1/asociaciones/15/solicitudes-revocacion")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"motivo\":\"Sin permiso solicitud\"}")
                .exchange()
                .expectStatus().isForbidden();

        webTestClient.post()
                .uri("/api/v1/solicitudes-cambio/501/aprobar")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.estadoSolicitud").isEqualTo("APROBADA")
                .jsonPath("$.idUsuarioValida").isEqualTo(VALIDADOR_USER_ID.toString());

        webTestClient.get()
                .uri("/api/v1/asociaciones/15")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenPersonalValidador)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.estadoAsociacion").isEqualTo("REVOCADO")
                .jsonPath("$.autorizado").isEqualTo(false);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Utilidades auxiliares
    // ─────────────────────────────────────────────────────────────────────────

    private static String buildJwt(UUID userId, String username, List<String> roles, List<String> perms) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim("username", username)
                .claim("correo", username + "@pj.ayacucho.gob.pe")
                .claim("roles", roles)
                .claim("authorities", perms)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(900)))
                .jwtID(UUID.randomUUID().toString())
                .build();

        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY_ID).build(),
                claims
        );
        signed.sign(signer);
        return signed.serialize();
    }

    private static MockResponse loginSuccessResponse(String token, String refreshToken) {
        return new MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"accessToken\":\"" + token + "\",\"refreshToken\":\"" + refreshToken + "\",\"tokenType\":\"Bearer\",\"expiresIn\":900}");
    }

    private static JWTClaimsSet parseClaims(String token) {
        try {
            SignedJWT signed = SignedJWT.parse(token);
            return signed.getJWTClaimsSet();
        } catch (Exception e) {
            return null;
        }
    }
}
