package com.fiap.mekano.serverless.auth.infrastructure.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.RegistryUnavailableException;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Contrato com as rotas internas do Registry (API_CONTRACTS 4.12 e 4.13). */
class RegistryHttpClientTest {

    private static final String CPF = "52998224725";
    private static final UUID ID = UUID.randomUUID();

    private final TokenService tokens = mock(TokenService.class);

    private HttpServer server;
    private int status = 200;
    private String result;
    private String responseBody = "";
    private long delayMillis;

    private String path;
    private String authorization;
    private String requestBody;

    @BeforeEach
    void setUp() throws IOException {
        when(tokens.generate(any(), org.mockito.ArgumentMatchers.anyLong())).thenReturn("token-interno");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path = exchange.getRequestURI().toString();
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (result != null) {
                exchange.getResponseHeaders().add(RegistryHttpClient.RESULT_HEADER, result);
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private RegistryHttpClient client(String url) {
        return new RegistryHttpClient(tokens, new ObjectMapper(), Optional.ofNullable(url), 500, 500);
    }

    private RegistryHttpClient client() {
        // barra final é tolerada
        return client("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v4/");
    }

    private void respond(int httpStatus, String resultHeader, String body) {
        status = httpStatus;
        result = resultHeader;
        responseBody = body;
    }

    @Test
    void findsCustomerSendingCpfInTheBodyWithShortServiceToken() {
        respond(200, null, "{\"uuid\":\"" + ID + "\",\"nome\":\"Ana\",\"ativo\":false,\"perfil\":\"cliente\"}");

        var customer = client().findByCpf(CPF).orElseThrow();

        assertEquals(ID, customer.id());
        assertEquals("Ana", customer.name());
        assertFalse(customer.active());
        assertEquals("cliente", customer.profile());
        assertEquals("/api/v4/internal/auth/clientes/consulta", path);
        assertEquals("{\"cpf\":\"" + CPF + "\"}", requestBody);
        assertEquals("Bearer token-interno", authorization);
        verify(tokens).generate(new TokenSubject("service:auth", null, List.of("service:auth")), 60);
    }

    @Test
    void verifiesTeamCredentialInTheRegistry() {
        respond(200, null, "{\"uuid\":\"" + ID + "\",\"nome\":\"Bia\",\"perfil\":\"mecanico\"}");

        var user = client().authenticate("bia", "s\"enha").orElseThrow();

        assertEquals("mecanico", user.profile());
        assertEquals("/api/v4/internal/auth/equipe/verificacao", path);
        assertTrue(requestBody.contains("\"usuario\":\"bia\""), requestBody);
        assertTrue(requestBody.contains("\"senha\":\"s\\\"enha\""), requestBody);
    }

    @Test
    void marked404And401AreBusinessRefusals() {
        respond(404, "not-found", "{}");
        assertTrue(client().findByCpf(CPF).isEmpty());

        respond(401, "invalid-credentials", "{}");
        assertTrue(client().authenticate("bia", "x").isEmpty());
    }

    @Test
    void unmarkedRefusalsAndServerErrorsMeanUnavailable() {
        // token service:auth recusado, URL errada, perfil negado, erro no Registry
        for (int code : new int[]{401, 404, 403, 400, 500, 502, 503, 302}) {
            respond(code, null, "{\"detail\":\"" + CPF + "\"}");

            var customer = assertThrows(RegistryUnavailableException.class, () -> client().findByCpf(CPF));
            var team = assertThrows(RegistryUnavailableException.class, () -> client().authenticate("u", "s"));

            assertEquals("status=" + code, customer.getMessage());
            assertEquals("status=" + code, team.getMessage());
        }
    }

    @Test
    void malformedSuccessBodyMeansUnavailable() {
        for (String body : new String[]{"", "xx", "[]", "{}",
                "{\"uuid\":\"nao-e-uuid\",\"nome\":\"A\",\"ativo\":true,\"perfil\":\"cliente\"}",
                "{\"uuid\":\"" + ID + "\",\"nome\":\"A\",\"ativo\":\"sim\",\"perfil\":\"cliente\"}",
                "{\"uuid\":\"" + ID + "\",\"nome\":\"A\",\"ativo\":true}"}) {
            respond(200, null, body);

            assertThrows(RegistryUnavailableException.class, () -> client().findByCpf(CPF), body);
        }
    }

    @Test
    void slowRegistryTimesOut() {
        delayMillis = 1500;
        respond(200, null, "{}");

        var exception = assertThrows(RegistryUnavailableException.class, () -> client().findByCpf(CPF));

        assertTrue(exception.getMessage().toLowerCase().contains("timeout"), exception.getMessage());
    }

    @Test
    void missingInvalidOrUnreachableUrlMeansUnavailableWithoutLeakingData() {
        for (String url : new String[]{null, "  ", "nao e uma url", "ftp://x", "http://127.0.0.1:1"}) {
            var exception = assertThrows(RegistryUnavailableException.class,
                    () -> client(url).authenticate("usuario-secreto", "senha-secreta"), String.valueOf(url));

            assertFalse(exception.getMessage().contains("secret"), exception.getMessage());
        }
    }
}
