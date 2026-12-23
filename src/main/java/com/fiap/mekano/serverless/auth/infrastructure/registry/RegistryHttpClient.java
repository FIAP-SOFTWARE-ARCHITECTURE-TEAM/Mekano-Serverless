package com.fiap.mekano.serverless.auth.infrastructure.registry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiap.mekano.serverless.auth.domain.Customer;
import com.fiap.mekano.serverless.auth.domain.TeamUser;
import com.fiap.mekano.serverless.auth.domain.TokenSubject;
import com.fiap.mekano.serverless.auth.domain.exception.RegistryUnavailableException;
import com.fiap.mekano.serverless.auth.domain.port.CustomerRepository;
import com.fiap.mekano.serverless.auth.domain.port.TeamUserRepository;
import com.fiap.mekano.serverless.auth.domain.port.TokenService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Consulta o Registry pelas rotas internas (CR-011, ADR-025): o login não acessa
 * o banco dele. Cada chamada leva um token {@code service:auth} de curta duração,
 * assinado pela própria função.
 *
 * <p>404 e 401 só valem como resposta de negócio com o cabeçalho
 * {@code X-Mekano-Auth-Result}. Sem ele (token recusado, URL errada, proxy), é
 * falha do Registry: 503, sem contar tentativa.
 */
@ApplicationScoped
public class RegistryHttpClient implements CustomerRepository, TeamUserRepository {

    static final String RESULT_HEADER = "X-Mekano-Auth-Result";
    static final String SERVICE_PROFILE = "service:auth";
    static final long TOKEN_TTL_SECONDS = 60;

    private final TokenService tokenService;
    private final ObjectMapper objectMapper;
    private final Optional<String> baseUrl;
    private final Duration timeout;
    private final HttpClient http;

    @Inject
    public RegistryHttpClient(
            TokenService tokenService,
            ObjectMapper objectMapper,
            @ConfigProperty(name = "mekano.auth.registry.url") Optional<String> baseUrl,
            @ConfigProperty(name = "mekano.auth.registry.connect-timeout-ms") long connectTimeoutMillis,
            @ConfigProperty(name = "mekano.auth.registry.timeout-ms") long timeoutMillis
    ) {
        this.tokenService = tokenService;
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.map(value -> withoutTrailingSlashes(value.trim()))
                .filter(value -> !value.isEmpty());
        this.timeout = Duration.ofMillis(timeoutMillis);
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMillis))
                .build();
    }

    @Override
    public Optional<Customer> findByCpf(String cpf) {
        HttpResponse<String> response = post("/internal/auth/clientes/consulta", Map.of("cpf", cpf));

        if (isRefusal(response, 404, "not-found")) {
            return Optional.empty();
        }

        JsonNode body = successBody(response);
        JsonNode active = body.get("ativo");
        if (active == null || !active.isBoolean()) {
            throw new RegistryUnavailableException("invalid-response");
        }

        return Optional.of(new Customer(
                uuid(body), text(body, "nome"), active.booleanValue(), text(body, "perfil")));
    }

    @Override
    public Optional<TeamUser> authenticate(String username, String password) {
        HttpResponse<String> response = post(
                "/internal/auth/equipe/verificacao",
                Map.of("usuario", username, "senha", password));

        if (isRefusal(response, 401, "invalid-credentials")) {
            return Optional.empty();
        }

        JsonNode body = successBody(response);
        return Optional.of(new TeamUser(uuid(body), text(body, "nome"), text(body, "perfil")));
    }

    private HttpResponse<String> post(String path, Map<String, String> payload) {
        String url = baseUrl.orElseThrow(() -> new RegistryUnavailableException("REGISTRY_API_URL ausente"));
        String token = tokenService.generate(
                new TokenSubject(SERVICE_PROFILE, null, List.of(SERVICE_PROFILE)), TOKEN_TTL_SECONDS);

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + path))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(payload)))
                    .build();

            // O get com prazo limita a chamada inteira, inclusive a leitura do corpo.
            var future = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
            try {
                return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } finally {
                future.cancel(true);
            }

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new RegistryUnavailableException("interrupted");
        } catch (ExecutionException exception) {
            throw new RegistryUnavailableException(exception.getCause().getClass().getSimpleName());
        } catch (TimeoutException exception) {
            throw new RegistryUnavailableException("timeout");
        } catch (Exception exception) {
            // URL inválida e afins: só o tipo, sem a mensagem.
            throw new RegistryUnavailableException(exception.getClass().getSimpleName());
        }
    }

    private boolean isRefusal(HttpResponse<String> response, int status, String result) {
        return response.statusCode() == status
                && response.headers().firstValue(RESULT_HEADER).filter(result::equals).isPresent();
    }

    private JsonNode successBody(HttpResponse<String> response) {
        if (response.statusCode() != 200) {
            throw new RegistryUnavailableException("status=" + response.statusCode());
        }
        try {
            JsonNode node = objectMapper.readTree(response.body());
            if (node == null || !node.isObject()) {
                throw new RegistryUnavailableException("invalid-response");
            }
            return node;
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new RegistryUnavailableException("invalid-response");
        }
    }

    private static String withoutTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static UUID uuid(JsonNode body) {
        try {
            return UUID.fromString(text(body, "uuid"));
        } catch (IllegalArgumentException exception) {
            throw new RegistryUnavailableException("invalid-response");
        }
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new RegistryUnavailableException("invalid-response");
        }
        return value.asText();
    }
}
