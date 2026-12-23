package com.fiap.mekano.serverless.auth.entrypoint;

import com.amazonaws.services.lambda.runtime.Context;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.application.AuthenticationService;
import com.fiap.mekano.serverless.auth.application.CpfValidator;
import com.fiap.mekano.serverless.auth.application.LoginAttemptLimiter;
import com.fiap.mekano.serverless.auth.application.ServiceAuthenticationService;
import com.fiap.mekano.serverless.auth.application.TeamAuthenticationService;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.exception.RegistryUnavailableException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.SecretReader;
import com.fiap.mekano.serverless.auth.domain.port.ServiceSecretStore;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import com.fiap.mekano.serverless.auth.infrastructure.jwt.Ed25519JwtTokenService;
import com.fiap.mekano.serverless.auth.support.FakeHasher;
import com.fiap.mekano.serverless.auth.support.InMemoryLoginAttemptStore;
import com.fiap.mekano.serverless.auth.support.MutableClock;
import com.fiap.mekano.serverless.auth.support.TestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Aceitação ponta a ponta da função (RN-062-6, RN-063-5, RN-064-6): handler,
 * serviços, limitador e emissor reais; só Registry, Secrets Manager e DynamoDB
 * são substituídos.
 */
class AuthLambdaTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CPF = "52998224725";
    private static final String CPF_MASKED = "529.982.247-25";
    private static final String PASSWORD = "Senha-Super-Secreta-123";
    private static final String SERVICE_SECRET = "segredo-do-servico-xyz";
    private static final UUID CUSTOMER_ID = UUID.randomUUID();
    private static final UUID TEAM_ID = UUID.randomUUID();

    private final KeyPair keyPair = TestKeys.generate();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-20T12:00:00Z"));
    private final InMemoryLoginAttemptStore store = new InMemoryLoginAttemptStore();

    private CustomerRepository customers;
    private TeamUserRepository team;
    private ServiceSecretStore serviceSecrets;
    private AuthLambda lambda;

    @BeforeEach
    void setUp() {
        customers = mock(CustomerRepository.class);
        team = mock(TeamUserRepository.class);
        serviceSecrets = mock(ServiceSecretStore.class);

        when(customers.findByCpf(CPF)).thenReturn(Optional.of(
                new Customer(CUSTOMER_ID, "Cliente Teste", true, "cliente")));
        when(team.authenticate("maria", PASSWORD)).thenReturn(Optional.of(
                new TeamUser(TEAM_ID, "Maria Silva", "mecanico")));
        when(serviceSecrets.findSecret("execution")).thenReturn(Optional.of(SERVICE_SECRET));

        var tokens = new Ed25519JwtTokenService(MAPPER, mock(SecretReader.class), clock, Optional.empty(),
                Optional.of(TestKeys.pemBase64(keyPair)), "mekano-api", "mekano-api", 900, "mekano-ed25519-01");
        var limiter = new LoginAttemptLimiter(store, new FakeHasher(), clock, 5, 15);

        lambda = new AuthLambda(
                new AuthenticationService(new CpfValidator(), customers, tokens, limiter),
                new TeamAuthenticationService(team, tokens, limiter),
                new ServiceAuthenticationService(serviceSecrets, tokens, limiter,
                        "execution,registry,billing,os,supplies-purchase,estoque"),
                MAPPER);
    }

    // ---------- helpers ----------

    private Map<String, Object> event(String path, String body, String ip) {
        Map<String, Object> http = new HashMap<>();
        http.put("method", "POST");
        http.put("path", path);
        if (ip != null) {
            http.put("sourceIp", ip);
        }
        Map<String, Object> event = new HashMap<>();
        event.put("rawPath", path);
        event.put("requestContext", Map.of("http", http));
        event.put("body", body);
        event.put("isBase64Encoded", false);
        return event;
    }

    private Map<String, Object> call(String path, String body, String ip) {
        return lambda.handleRequest(event(path, body, ip), null);
    }

    private Map<String, Object> customer(String cpf, String ip) {
        return call("/auth/token", "{\"cpf\":\"" + cpf + "\"}", ip);
    }

    private Map<String, Object> team(String user, String password, String ip) {
        return call("/auth/token/equipe", "{\"usuario\":\"" + user + "\",\"senha\":\"" + password + "\"}", ip);
    }

    private Map<String, Object> service(String id, String secret, String ip) {
        return call("/auth/token/servico", "{\"identificador\":\"" + id + "\",\"segredo\":\"" + secret + "\"}", ip);
    }

    private JsonNode body(Map<String, Object> response) throws Exception {
        return MAPPER.readTree(response.get("body").toString());
    }

    private JsonNode claims(Map<String, Object> response) throws Exception {
        String jwt = body(response).get("access_token").asText();
        String[] parts = jwt.split("\\.");

        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(keyPair.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));

        return MAPPER.readTree(Base64.getUrlDecoder().decode(parts[1]));
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> headers(Map<String, Object> response) {
        return (Map<String, String>) response.get("headers");
    }

    // ---------- RN-062: login do cliente ----------

    @Test
    void activeCustomerReceivesTokenWithClienteGroup() throws Exception {
        Map<String, Object> response = customer(CPF_MASKED, "10.0.0.1");

        assertEquals(200, response.get("statusCode"));
        assertEquals("no-store", headers(response).get("cache-control"));
        assertEquals("Bearer", body(response).get("token_type").asText());
        assertEquals(900, body(response).get("expires_in").asInt());

        JsonNode claims = claims(response);
        assertEquals(CUSTOMER_ID.toString(), claims.get("sub").asText());
        assertEquals("Cliente Teste", claims.get("name").asText());
        assertEquals(List.of("cliente"), List.of(claims.get("groups").get(0).asText()));
        assertEquals(1, claims.get("groups").size());
        assertEquals("mekano-api", claims.get("iss").asText());
        assertEquals("mekano-api", claims.get("aud").asText());
        verify(customers).findByCpf(CPF);
    }

    @Test
    void unknownAndInactiveCpfGetIdenticalUniform401() throws Exception {
        String other = "11144477735";
        when(customers.findByCpf(other)).thenReturn(Optional.empty());
        when(customers.findByCpf(CPF)).thenReturn(Optional.of(
                new Customer(CUSTOMER_ID, "Inativo", false, "cliente")));

        Map<String, Object> unknown = customer(other, "10.0.0.1");
        Map<String, Object> inactive = customer(CPF, "10.0.0.2");

        assertEquals(401, unknown.get("statusCode"));
        assertEquals(401, inactive.get("statusCode"));
        assertEquals("AUTHENTICATION_FAILED", body(unknown).get("error").asText());
        assertEquals(body(unknown).get("error"), body(inactive).get("error"));
        assertEquals(body(unknown).size(), body(inactive).size());
        assertFalse(unknown.get("body").toString().contains("access_token"));
        assertEquals("no-store", headers(unknown).get("cache-control"));
    }

    @Test
    void formatErrorsReturn400WithoutToken() throws Exception {
        assertEquals("CPF_REQUIRED", body(call("/auth/token", "{}", null)).get("error").asText());
        assertEquals("CPF_REQUIRED", body(call("/auth/token", "{\"cpf\":\"  \"}", null)).get("error").asText());
        assertEquals("CPF_REQUIRED", body(call("/auth/token", "{\"cpf\":null}", null)).get("error").asText());
        assertEquals("CPF_INVALID", body(customer("123", null)).get("error").asText());
        assertEquals("CPF_INVALID", body(customer("111.111.111-11", null)).get("error").asText());
        assertEquals("CPF_INVALID", body(customer("52998224724", null)).get("error").asText());
        assertEquals("CPF_REQUIRED", body(call("/auth/token", "{\"cpf\":{\"a\":1}}", null)).get("error").asText());
        assertEquals(400, customer("123", null).get("statusCode"));
        verify(customers, never()).findByCpf(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void invalidJsonReturns400() throws Exception {
        for (String bad : List.of("não é json", "", "[1,2]", "\"texto\"", "null", "{")) {
            Map<String, Object> response = call("/auth/token", bad, null);
            assertEquals(400, response.get("statusCode"), bad);
            assertEquals("INVALID_JSON", body(response).get("error").asText(), bad);
        }

        Map<String, Object> badBase64 = event("/auth/token", "%%%", null);
        badBase64.put("isBase64Encoded", true);
        assertEquals("INVALID_JSON", body(lambda.handleRequest(badBase64, null)).get("error").asText());
    }

    @Test
    void acceptsBase64BodyMapBodyAndMissingBody() throws Exception {
        Map<String, Object> base64 = event("/auth/token",
                Base64.getEncoder().encodeToString("{\"cpf\":\"52998224725\"}".getBytes(StandardCharsets.UTF_8)), null);
        base64.put("isBase64Encoded", true);
        assertEquals(200, lambda.handleRequest(base64, null).get("statusCode"));

        Map<String, Object> mapBody = event("/auth/token", null, null);
        mapBody.put("body", Map.of("cpf", CPF));
        assertEquals(200, lambda.handleRequest(mapBody, null).get("statusCode"));

        Map<String, Object> noBody = event("/auth/token", null, null);
        assertEquals("CPF_REQUIRED", body(lambda.handleRequest(noBody, null)).get("error").asText());
        assertEquals("CPF_REQUIRED", body(lambda.handleRequest(null, null)).get("error").asText());
    }

    @Test
    void directInvocationWithoutPathIsCustomerLoginAndUsesContextRequestId() throws Exception {
        Context context = mock(Context.class);
        when(context.getAwsRequestId()).thenReturn("req-123");

        Map<String, Object> response = lambda.handleRequest(Map.of("body", "{\"cpf\":\"123\"}"), context);

        assertEquals(400, response.get("statusCode"));
        assertEquals("req-123", body(response).get("request_id").asText());
        assertEquals("local", body(call("/auth/token", "{}", null)).get("request_id").asText());
    }

    @Test
    void unexpectedFailureReturns500WithoutDetails() throws Exception {
        when(customers.findByCpf(CPF)).thenThrow(new IllegalStateException("db down: senha=xyz"));

        Map<String, Object> response = customer(CPF, "10.0.0.1");

        assertEquals(500, response.get("statusCode"));
        assertEquals("INTERNAL_ERROR", body(response).get("error").asText());
        assertFalse(response.get("body").toString().contains("xyz"));
    }

    // ---------- RN-063: equipe e serviço ----------

    @Test
    void teamMemberReceivesTokenWithRegisteredProfile() throws Exception {
        Map<String, Object> response = team("maria", PASSWORD, "10.0.0.1");

        assertEquals(200, response.get("statusCode"));
        JsonNode claims = claims(response);
        assertEquals(TEAM_ID.toString(), claims.get("sub").asText());
        assertEquals("Maria Silva", claims.get("name").asText());
        assertEquals("mecanico", claims.get("groups").get(0).asText());
        assertEquals("mekano-api", claims.get("iss").asText());
        assertEquals(900, body(response).get("expires_in").asInt());
    }

    @Test
    void teamWrongPasswordUnknownAndInactiveUserGetSame401() throws Exception {
        Map<String, Object> wrong = team("maria", "errada", "10.0.0.1");
        Map<String, Object> unknown = team("ghost", PASSWORD, "10.0.0.2");

        assertEquals(401, wrong.get("statusCode"));
        assertEquals(401, unknown.get("statusCode"));
        assertEquals(wrong.get("body").toString().replaceAll("\"request_id\":\"[^\"]*\"", ""),
                unknown.get("body").toString().replaceAll("\"request_id\":\"[^\"]*\"", ""));
        assertEquals("AUTHENTICATION_FAILED", body(wrong).get("error").asText());
    }

    @Test
    void teamFormatErrorsReturn400() throws Exception {
        assertEquals("USUARIO_REQUIRED", body(call("/auth/token/equipe", "{\"senha\":\"x\"}", null)).get("error").asText());
        assertEquals("SENHA_REQUIRED", body(call("/auth/token/equipe", "{\"usuario\":\"maria\"}", null)).get("error").asText());
        assertEquals("INVALID_JSON", body(call("/auth/token/equipe", "xx", null)).get("error").asText());
    }

    @Test
    void serviceReceivesTokenWithServiceProfile() throws Exception {
        Map<String, Object> response = service("execution", SERVICE_SECRET, "10.0.0.1");

        assertEquals(200, response.get("statusCode"));
        JsonNode claims = claims(response);
        assertEquals("service:execution", claims.get("sub").asText());
        assertEquals("service:execution", claims.get("groups").get(0).asText());
        assertFalse(claims.has("name"));
    }

    @Test
    void serviceWrongSecretAndUnknownIdentifierGetSame401AndFormatErrors400() throws Exception {
        Map<String, Object> wrong = service("execution", "errado", "10.0.0.1");
        Map<String, Object> unknown = service("desconhecido", SERVICE_SECRET, "10.0.0.2");

        assertEquals(401, wrong.get("statusCode"));
        assertEquals(401, unknown.get("statusCode"));
        assertEquals("AUTHENTICATION_FAILED", body(unknown).get("error").asText());
        assertEquals("IDENTIFICADOR_REQUIRED", body(call("/auth/token/servico", "{\"segredo\":\"x\"}", null)).get("error").asText());
        assertEquals("SEGREDO_REQUIRED", body(call("/auth/token/servico", "{\"identificador\":\"os\"}", null)).get("error").asText());
    }

    @Test
    void restApiV1EventShapeIsRoutedAndOriginIsRead() throws Exception {
        Map<String, Object> v1 = new HashMap<>();
        v1.put("path", "/auth/token/servico");
        v1.put("requestContext", Map.of("identity", Map.of("sourceIp", "198.51.100.4")));
        v1.put("body", "{\"identificador\":\"execution\",\"segredo\":\"errado\"}");

        for (int i = 0; i < 5; i++) {
            assertEquals(401, lambda.handleRequest(v1, null).get("statusCode"));
        }
        assertEquals(429, lambda.handleRequest(v1, null).get("statusCode"));
    }

    @Test
    void httpContextPathIsUsedWhenThereIsNoRawPath() throws Exception {
        Map<String, Object> event = new HashMap<>();
        event.put("requestContext", Map.of("http", Map.of("path", "/auth/token/equipe")));
        event.put("body", "{\"usuario\":\"maria\",\"senha\":\"" + PASSWORD + "\"}");

        assertEquals(200, lambda.handleRequest(event, null).get("statusCode"));
    }

    // ---------- ADR-025: Registry indisponível ----------

    @Test
    void registryUnavailableReturns503AndNeverCountsAsFailedAttempt() throws Exception {
        when(customers.findByCpf(CPF)).thenThrow(new RegistryUnavailableException("status=500"));
        when(team.authenticate("maria", PASSWORD)).thenThrow(new RegistryUnavailableException("timeout"));

        for (int i = 0; i < 8; i++) {
            Map<String, Object> customerResponse = customer(CPF, "10.0.0.1");
            Map<String, Object> teamResponse = team("maria", PASSWORD, "10.0.0.1");

            assertEquals(503, customerResponse.get("statusCode"));
            assertEquals(503, teamResponse.get("statusCode"));
            assertEquals("SERVICE_UNAVAILABLE", body(customerResponse).get("error").asText());
            assertEquals("no-store", headers(teamResponse).get("cache-control"));
            assertNotNull(body(teamResponse).get("request_id"));
        }

        assertTrue(store.items.isEmpty(), "503 não conta tentativa");
    }

    // ---------- RN-064: limite de tentativas ----------

    @Test
    void fiveWrongAttemptsBlockCpfFor15MinutesEvenWithCorrectCredential() throws Exception {
        when(customers.findByCpf(CPF)).thenReturn(Optional.empty());

        // as 5 tentativas erradas respondem 401 (a 5ª também)
        for (int i = 0; i < 5; i++) {
            assertEquals(401, customer(CPF, "10.0.0." + i).get("statusCode"), "tentativa " + (i + 1));
        }

        // cliente ativo e correto, durante o bloqueio: 429, sem consultar o Registry
        org.mockito.Mockito.clearInvocations(customers);
        when(customers.findByCpf(CPF)).thenReturn(Optional.of(
                new Customer(CUSTOMER_ID, "Cliente Teste", true, "cliente")));

        clock.advance(Duration.ofMinutes(5));
        Map<String, Object> blocked = customer(CPF, "10.0.0.99");

        assertEquals(429, blocked.get("statusCode"));
        assertEquals("600", headers(blocked).get("retry-after"));
        assertEquals("no-store", headers(blocked).get("cache-control"));
        assertEquals("TOO_MANY_ATTEMPTS", body(blocked).get("error").asText());
        assertEquals(600, body(blocked).get("retry_after_seconds").asInt());
        assertNotNull(body(blocked).get("request_id"));
        assertFalse(blocked.get("body").toString().contains("access_token"));
        verify(customers, never()).findByCpf(org.mockito.ArgumentMatchers.anyString());

        // bloqueio termina após 15 minutos: token emitido e contador volta a zero
        clock.advance(Duration.ofMinutes(10));
        assertEquals(200, customer(CPF, "10.0.0.99").get("statusCode"));
        assertEquals(0, store.attempts("CPF#" + new FakeHasher().hash(CPF)));
    }

    @Test
    void correctLoginBeforeLimitResetsCounter() {
        when(customers.findByCpf(CPF)).thenReturn(Optional.empty());
        for (int i = 0; i < 3; i++) {
            customer(CPF, "10.0.0.1");
        }
        when(customers.findByCpf(CPF)).thenReturn(Optional.of(
                new Customer(CUSTOMER_ID, "Cliente Teste", true, "cliente")));

        assertEquals(200, customer(CPF, "10.0.0.1").get("statusCode"));
        assertEquals(0, store.attempts("CPF#" + new FakeHasher().hash(CPF)));
    }

    @Test
    void nonexistentCpfIsAlsoBlockedWithSameResponseAsExistingOne() {
        String ghost = "11144477735";
        when(customers.findByCpf(ghost)).thenReturn(Optional.empty());

        for (int i = 0; i < 5; i++) {
            assertEquals(401, customer(ghost, "10.0.0." + i).get("statusCode"));
        }

        assertEquals(429, customer(ghost, "10.0.0.50").get("statusCode"));
    }

    @Test
    void formatErrorsDoNotCountTowardsBlocking() {
        for (int i = 0; i < 6; i++) {
            assertEquals(400, customer("123", "10.0.0.1").get("statusCode"));
            assertEquals(400, call("/auth/token", "xx", "10.0.0.1").get("statusCode"));
            assertEquals(400, call("/auth/token", "{}", "10.0.0.1").get("statusCode"));
        }

        assertEquals(200, customer(CPF, "10.0.0.1").get("statusCode"));
        assertTrue(store.items.isEmpty());
    }

    @Test
    void fiveWrongAttemptsFromSameOriginBlockOtherCpfsAndTeamUsers() {
        when(customers.findByCpf(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
        String[] cpfs = {"11144477735", "39053344705", "12345678909", "10000000108", "20000000299"};
        for (String cpf : cpfs) {
            assertEquals(401, customer(cpf, "203.0.113.7").get("statusCode"));
        }

        // CPF e usuário que ainda não tinham erro, da mesma origem, são recusados
        assertEquals(429, customer("30000000388", "203.0.113.7").get("statusCode"));
        assertEquals(429, team("maria", PASSWORD, "203.0.113.7").get("statusCode"));
        assertEquals(429, service("execution", SERVICE_SECRET, "203.0.113.7").get("statusCode"));
        // outra origem segue livre
        assertEquals(200, team("maria", PASSWORD, "203.0.113.8").get("statusCode"));
    }

    @Test
    void fiveWrongPasswordsBlockTeamUserEvenWithCorrectPassword() {
        for (int i = 0; i < 5; i++) {
            assertEquals(401, team("maria", "errada" + i, "10.0.0." + i).get("statusCode"));
        }

        Map<String, Object> blocked = team("maria", PASSWORD, "10.0.0.77");

        assertEquals(429, blocked.get("statusCode"));
        assertFalse(blocked.get("body").toString().contains("access_token"));
        verify(team, org.mockito.Mockito.times(5)).authenticate(
                org.mockito.ArgumentMatchers.eq("maria"), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void serviceLoginIsLimitedOnlyByOrigin() {
        for (int i = 0; i < 5; i++) {
            assertEquals(401, service("execution", "errado" + i, "10.9.9.9").get("statusCode"));
        }

        assertEquals(429, service("execution", SERVICE_SECRET, "10.9.9.9").get("statusCode"));
        verify(serviceSecrets, org.mockito.Mockito.times(5)).findSecret("execution");
        assertEquals(1, store.items.size());
    }

    @Test
    void nothingSensitiveIsStoredOrLogged() {
        List<String> logged = new java.util.ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record.getMessage() + " " + java.util.Arrays.toString(record.getParameters()));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        java.util.logging.Logger root = java.util.logging.Logger.getLogger("");
        root.addHandler(handler);

        try {
            when(customers.findByCpf(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
            for (int i = 0; i < 6; i++) {
                customer(CPF, "203.0.113.7");
            }
            team("maria", "errada-segredo", "203.0.113.8");
            service("execution", "segredo-errado-xyz", "203.0.113.9");
            when(customers.findByCpf(CPF)).thenThrow(new IllegalStateException("falha"));
            store.items.clear();
            customer(CPF, "203.0.113.10");
        } finally {
            root.removeHandler(handler);
        }

        for (String key : store.items.keySet()) {
            assertFalse(key.contains(CPF) || key.contains("maria") || key.contains("203.0.113"));
        }
        assertFalse(logged.isEmpty(), "o teste precisa observar os logs emitidos");
        for (String line : logged) {
            for (String secret : List.of(CPF, CPF_MASKED, "errada-segredo", "segredo-errado-xyz", PASSWORD,
                    SERVICE_SECRET, "203.0.113", "eyJ")) {
                assertFalse(line.contains(secret), line);
            }
        }
    }

    @Test
    void unexpectedErrorLogsOnlyClassAndCorrelationNotExceptionMessage() {
        List<String> logged = new java.util.ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record.getMessage() + " " + java.util.Arrays.toString(record.getParameters())
                        + " thrown=" + record.getThrown());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        java.util.logging.Logger root = java.util.logging.Logger.getLogger("");
        root.addHandler(handler);

        Map<String, Object> response;
        try {
            when(customers.findByCpf(CPF)).thenThrow(
                    new IllegalStateException("connect to db-host.internal:5432 as svc_user failed"));
            response = customer(CPF, "203.0.113.10");
        } finally {
            root.removeHandler(handler);
        }

        assertEquals(500, response.get("statusCode"));
        String all = String.join("\n", logged);
        assertTrue(all.contains("IllegalStateException"), all);
        assertTrue(all.contains("requestId="), all);
        assertFalse(all.contains("db-host.internal") || all.contains("svc_user"), all);
        assertTrue(logged.stream().noneMatch(l -> l.contains("thrown=java")), all);
    }
}
